"""HTTP layer of the sidecar (ADR-081 §1).

Rules of this module: it keeps no state between requests, calls nothing outside, and never writes listing text, image
bytes, recognised text or vectors to a log or into an error answer.
"""

import io
import logging
import os
import threading
from contextlib import asynccontextmanager
from dataclasses import replace
from pathlib import Path

from fastapi import FastAPI, File, Request, UploadFile
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from PIL import Image, ImageChops, ImageOps
from pydantic import BaseModel, ConfigDict, Field
from starlette.exceptions import HTTPException

from . import limits, logos, models, objects, reading
from .engines import Embedder, Looker, OcrEngine, PaddleOcrEngine, SentenceEmbedder, SiglipLooker

log = logging.getLogger("ai-sidecar")

RETRY_AFTER_SECONDS = "5"

# the names of the engines, as /health and AI_SIDECAR_ENGINES say them
ENGINES = ("ocr", "embed", "look")


def engines_of(text: str) -> tuple[str, ...]:
    """``AI_SIDECAR_ENGINES`` (ADR-133): the engines to load, separated by commas; empty or ``all`` is every one. An unknown name stops the start."""
    names = {name.strip().lower() for name in text.split(",") if name.strip()}
    if not names or names == {"all"}:
        return ENGINES
    if names - set(ENGINES):
        raise ValueError("AI_SIDECAR_ENGINES names ocr, embed and look, or all")
    return tuple(engine for engine in ENGINES if engine in names)


class ApiError(Exception):
    def __init__(self, status: int, code: str, retry: bool = False):
        super().__init__(code)
        self.status = status
        self.code = code
        self.retry = retry


def _error(status: int, code: str, retry: bool = False) -> JSONResponse:
    headers = {"Retry-After": RETRY_AFTER_SECONDS} if retry else None
    return JSONResponse({"error": code}, status_code=status, headers=headers)


class Slot:
    """One engine: loaded once in the background, then used by one request at a time. An engine that is off is never loaded."""

    def __init__(self, name: str, model_id: str, engine, off: bool = False):
        self.name = name
        self.model_id = model_id
        self.engine = engine
        self.off = off
        self.ready = False
        self._busy = threading.Lock()

    def load(self) -> None:
        if self.off:
            log.info("%s is off", self.name)
            return
        try:
            self.engine.load()
            self.ready = True
            log.info("%s is ready", self.name)
        except Exception as e:  # the service stays up and says "not ready"
            log.error("%s could not be loaded: %s", self.name, type(e).__name__)

    def run(self, work, wait_seconds: float):
        if self.off:
            # not a delay: it is not loaded on this server, so no Retry-After
            raise ApiError(503, "off")
        if not self.ready:
            raise ApiError(503, "not_ready", retry=True)
        if not self._busy.acquire(timeout=wait_seconds):
            raise ApiError(503, "busy", retry=True)
        try:
            return work(self.engine)
        except ApiError:
            raise
        except Exception as e:
            # only the type: the message of a library error can quote the input
            log.error("%s failed: %s", self.name, type(e).__name__)
            raise ApiError(500, "engine_failed") from None
        finally:
            self._busy.release()


class BodyLimit:
    """Refuses a body larger than the route allows, by its Content-Length and again while it is received."""

    def __init__(self, app, limits_by_path: dict[str, int]):
        self.app = app
        self.limits_by_path = limits_by_path

    async def __call__(self, scope, receive, send):
        limit = self.limits_by_path.get(scope.get("path")) if scope["type"] == "http" else None
        if limit is None:
            await self.app(scope, receive, send)
            return
        declared = dict(scope["headers"]).get(b"content-length")
        if declared is not None and (not declared.isdigit() or int(declared) > limit):
            await _error(413, "too_large")(scope, receive, send)
            return
        # read the whole body here (it is bounded), then hand it on, so that nothing downstream sees an oversize one
        chunks: list[bytes] = []
        received = 0
        while True:
            message = await receive()
            if message["type"] == "http.disconnect":
                return
            chunk = message.get("body", b"")
            received += len(chunk)
            if received > limit:
                await _error(413, "too_large")(scope, receive, send)
                return
            chunks.append(chunk)
            if not message.get("more_body", False):
                break
        pending = [{"type": "http.request", "body": b"".join(chunks), "more_body": False}]

        async def replay():
            return pending.pop() if pending else await receive()

        await self.app(scope, replay, send)


class EmbedRequest(BaseModel):
    model_config = ConfigDict(extra="forbid", strict=True)

    texts: list[str] = Field(min_length=1, max_length=limits.MAX_TEXTS)


WHITE = (255, 255, 255)
# the second ground of a design with light ink on a transparent ground, and how light an ink is that can vanish on white
DARK = (24, 24, 24)
LIGHT_INK = 200


def upright_image(data: bytes) -> Image.Image:
    """Checks the format by content and the pixel count from the header before any pixel is decoded. RGBA when the picture
    can be seen through, else RGB."""
    if not data:
        raise ApiError(400, "empty_image")
    if len(data) > limits.MAX_IMAGE_BYTES:
        raise ApiError(413, "too_large")
    try:
        image = Image.open(io.BytesIO(data), formats=limits.IMAGE_FORMATS)
    except Image.DecompressionBombError:
        raise ApiError(413, "too_many_pixels") from None
    except Exception:
        raise ApiError(415, "unsupported_image") from None
    if image.width * image.height > limits.MAX_IMAGE_PIXELS:
        raise ApiError(413, "too_many_pixels")
    try:
        upright = ImageOps.exif_transpose(image)
        clear = upright.mode in ("RGBA", "LA") or "transparency" in upright.info
        return upright.convert("RGBA" if clear else "RGB")
    except Exception:
        raise ApiError(415, "unsupported_image") from None


def on_ground(image: Image.Image, colour: tuple[int, int, int]) -> Image.Image:
    """An RGBA design as printed on this colour; any other picture as it is."""
    if image.mode != "RGBA":
        return image
    canvas = Image.new("RGBA", image.size, colour + (255,))
    canvas.alpha_composite(image)
    return canvas.convert("RGB")


def decode_image(data: bytes) -> Image.Image:
    """The picture as the models see it: a design with a transparent background as printed on white."""
    return on_ground(upright_image(data), WHITE)


def has_light_ink(image: Image.Image) -> bool:
    """Whether a picture that can be seen through has a solid pixel light enough to vanish on white."""
    if image.mode != "RGBA":
        return False
    alpha = image.getchannel("A")
    if alpha.getextrema()[0] == 255:
        return False
    light = image.convert("L").point(lambda value: 255 if value >= LIGHT_INK else 0)
    return ImageChops.multiply(light, alpha.point(lambda value: 255 if value >= 128 else 0)).getbbox() is not None


def recover_rotation(engine: OcrEngine, image: Image.Image, lines: list) -> list:
    """Retry only a reading made wholly of weak, tall regions. Keep the original if coverage or confidence does not improve."""
    if not lines or any(line.confidence >= 0.6 or line.box[3] - line.box[1] < 2 * (line.box[2] - line.box[0]) for line in lines):
        return lines

    width, height = image.size
    for turn in (Image.Transpose.ROTATE_270, Image.Transpose.ROTATE_90):
        try:
            turned = engine.read(image.transpose(turn))
        except Exception as e:
            log.warning("OCR rotation retry failed: %s", type(e).__name__)
            return lines
        if not turned or any(line.confidence < 0.85 or line.box[2] - line.box[0] <= line.box[3] - line.box[1] for line in turned):
            continue
        restored = []
        for line in turned:
            left, top, right, bottom = line.box
            # The inverse of the tested quarter turn, in the original upright image's pixel coordinates.
            box = ((top, height - right, bottom, height - left) if turn == Image.Transpose.ROTATE_270
                   else (width - bottom, left, width - top, right))
            restored.append(replace(line, box=box))
        if all(any(reading.same_region(line.box, other.box) for other in restored) for line in lines):
            return reading.merged([[], restored])
    return lines


def read_picture(engine: OcrEngine, data: bytes, dark_copy: bool, rotation_retry: bool = False) -> list:
    """The lines of a picture. With ``dark_copy``, light ink on a transparent ground is also read on a dark ground: white
    print for a dark shirt is not there at all on white. The reading on white stands where both find a line."""
    if not dark_copy:
        image = decode_image(data)
        lines = engine.read(image)
        return recover_rotation(engine, image, lines) if rotation_retry else lines
    upright = upright_image(data)
    dark = on_ground(upright, DARK) if has_light_ink(upright) else None
    image = on_ground(upright, WHITE)
    del upright
    lines = engine.read(image)
    if dark is not None:
        return reading.merged([lines, engine.read(dark)])
    return recover_rotation(engine, image, lines) if rotation_retry else lines


def create_app(ocr: OcrEngine, embedder: Embedder, looker: Looker, load_in_background: bool = True,
               ocr_wait_seconds: float = 0.0, embed_wait_seconds: float = 8.0,
               look_wait_seconds: float = 0.0, logo_grid: str = "standard", engines: tuple[str, ...] = ENGINES,
               ocr_dark_copy: bool = False, ocr_rotation_retry: bool = False) -> FastAPI:
    if logo_grid not in logos.GRIDS:
        raise ValueError("The grid of the logo search is standard or fine")
    ocr_slot = Slot("ocr", models.OCR_MODEL_ID, ocr, off="ocr" not in engines)
    embed_slot = Slot("embed", models.EMBEDDING.id, embedder, off="embed" not in engines)
    look_slot = Slot("look", models.LOOK.id, looker, off="look" not in engines)

    @asynccontextmanager
    async def lifespan(app: FastAPI):
        def load():
            embed_slot.load()
            ocr_slot.load()
            look_slot.load()

        if load_in_background:
            threading.Thread(target=load, name="model-loader", daemon=True).start()
        else:
            load()
        yield

    app = FastAPI(lifespan=lifespan, docs_url=None, redoc_url=None, openapi_url=None)
    app.add_middleware(BodyLimit, limits_by_path={
        "/internal/ocr": limits.MAX_IMAGE_REQUEST_BYTES,
        "/internal/look": limits.MAX_IMAGE_REQUEST_BYTES,
        "/internal/logo": limits.MAX_IMAGE_REQUEST_BYTES,
        "/internal/embed": limits.MAX_EMBED_REQUEST_BYTES,
    })

    @app.exception_handler(ApiError)
    async def api_error(request: Request, e: ApiError):
        return _error(e.status, e.code, e.retry)

    # FastAPI's own validation answer repeats the input: it is replaced
    @app.exception_handler(RequestValidationError)
    async def invalid(request: Request, e: RequestValidationError):
        return _error(422, "invalid_request")

    @app.exception_handler(HTTPException)
    async def http_error(request: Request, e: HTTPException):
        return _error(e.status_code, "invalid_request")

    @app.get("/health")
    def health():
        health = {slot.name: {"ready": slot.ready, "model": slot.model_id} | ({"off": True} if slot.off else {})
                  for slot in (ocr_slot, embed_slot, look_slot)}
        if ocr_dark_copy:
            health["ocr"]["darkCopy"] = True
        if ocr_rotation_retry:
            health["ocr"]["rotationRetry"] = True
        return health

    # plain functions: FastAPI runs them on a worker thread, so /health answers while a model works
    # a picture is decoded inside its engine's turn: decoded before it, each request of a burst held its pixels and the container
    # ran out of memory (ADR-136)
    @app.post("/internal/ocr")
    def read_text(image: UploadFile = File()):
        data = image.file.read(limits.MAX_IMAGE_BYTES + 1)
        lines = ocr_slot.run(lambda engine: read_picture(engine, data, ocr_dark_copy, ocr_rotation_retry), ocr_wait_seconds)
        return {
            "engine": models.OCR_ENGINE,
            "model": models.OCR_MODEL_ID,
            "lines": [{"text": line.text, "confidence": line.confidence, "box": list(line.box)}
                      for line in lines[:limits.MAX_OCR_LINES]],
            "truncated": len(lines) > limits.MAX_OCR_LINES,
        }

    # one picture in, the best score of every object of the list out; the threshold is the caller's (ADR-112). With
    # ``vectors=true`` also the image vector of every part, for the caller's gallery of logos (ADR-118)
    @app.post("/internal/look")
    def look(image: UploadFile = File(), vectors: bool = False):
        data = image.file.read(limits.MAX_IMAGE_BYTES + 1)
        if not vectors:
            found = look_slot.run(lambda engine: objects.look(engine, decode_image(data)), look_wait_seconds)
            return {"model": models.LOOK.id, "list": objects.LIST_VERSION, "objects": found}
        found, parts = look_slot.run(lambda engine: logos.look(engine, decode_image(data), logo_grid), look_wait_seconds)
        return {"model": models.LOOK.id, "list": objects.LIST_VERSION, "objects": found, "dims": models.LOOK_DIMENSIONS,
                "parts": parts}

    # one logo in, its image vector out, without the empty paper around it (ADR-118)
    @app.post("/internal/logo")
    def logo(image: UploadFile = File()):
        data = image.file.read(limits.MAX_IMAGE_BYTES + 1)
        return logos.answer_of(look_slot.run(lambda engine: logos.vector(engine, decode_image(data)), look_wait_seconds))

    @app.post("/internal/embed")
    def embed(request: EmbedRequest):
        if any(not text.strip() or len(text) > limits.MAX_TEXT_CHARS for text in request.texts):
            raise ApiError(422, "invalid_text")
        vectors = embed_slot.run(lambda engine: engine.embed(request.texts), embed_wait_seconds)
        return {"model": models.EMBEDDING.id, "dims": models.EMBEDDING_DIMENSIONS, "vectors": vectors}

    return app


def production_app() -> FastAPI:
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s %(message)s")
    root = Path(os.environ.get("AI_SIDECAR_MODEL_ROOT", "/models"))
    threads = max(1, int(os.environ.get("AI_SIDECAR_THREADS", "2")))
    listed = objects.load_list(Path(__file__).resolve().parent.parent / f"{objects.LIST_VERSION}.yaml")
    looker = SiglipLooker(root / models.LOOK.directory, [one.code for one in listed], threads)
    return create_app(PaddleOcrEngine(root, threads), SentenceEmbedder(root, threads), looker,
                      logo_grid=os.environ.get("AI_SIDECAR_LOGO_GRID", "standard"),
                      engines=engines_of(os.environ.get("AI_SIDECAR_ENGINES", "all")),
                      ocr_dark_copy=os.environ.get("AI_SIDECAR_OCR_DARK_COPY", "").strip().lower() == "true",
                      ocr_rotation_retry=os.environ.get("AI_SIDECAR_OCR_ROTATION_RETRY", "").strip().lower() == "true")
