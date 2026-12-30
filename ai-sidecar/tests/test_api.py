"""The HTTP layer with fake engines. Every text and picture here is made up."""

import io
import logging

import pytest
from fastapi.testclient import TestClient
from PIL import Image

from app import limits, models, objects
from app.engines import OcrLine
from app.main import ENGINES, create_app, engines_of

SECRET_TEXT = "moonlit otter club"


class FakeOcr:
    def __init__(self, lines=None, error=None, load_error=None):
        self.lines = lines if lines is not None else [OcrLine(SECRET_TEXT, 0.97, (1, 2, 30, 12))]
        self.error = error
        self.load_error = load_error
        self.seen = []

    def load(self):
        if self.load_error:
            raise self.load_error

    def read(self, image):
        self.seen.append((image.mode, image.size, image.getpixel((0, 0))))
        if self.error:
            raise self.error
        return self.lines


class FakeEmbedder:
    def __init__(self, error=None):
        self.error = error

    def load(self):
        pass

    def embed(self, texts):
        if self.error:
            raise self.error
        return [[float(i)] * models.EMBEDDING_DIMENSIONS for i, _ in enumerate(texts)]


class FakeLooker:
    def __init__(self, scores=None, error=None, load_error=None):
        self.scores = scores if scores is not None else {"smartphone": 0.5}
        self.error = error
        self.load_error = load_error
        self.during = None
        self.seen = []

    def load(self):
        if self.load_error:
            raise self.load_error

    def look(self, pictures):
        self.seen.extend(picture.size for picture in pictures)
        if self.during:
            during, self.during = self.during, None
            during()
        if self.error:
            raise self.error
        return [objects.Seen(dict(self.scores), self.vector(picture)) for picture in pictures]

    def vector(self, picture):
        return [1.0] + [0.0] * (models.LOOK_DIMENSIONS - 1)


def client(ocr=None, embedder=None, looker=None, **settings):
    return TestClient(create_app(ocr or FakeOcr(), embedder or FakeEmbedder(), looker or FakeLooker(),
                                 load_in_background=False, **settings))


def picture(fmt="PNG", size=(40, 20), mode="RGB", color=(255, 255, 255)):
    out = io.BytesIO()
    Image.new(mode, size, color).save(out, format=fmt)
    return out.getvalue()


def upload(c, data):
    return c.post("/internal/ocr", files={"image": ("design", data, "application/octet-stream")})


def test_health_names_the_pinned_models():
    with client() as c:
        body = c.get("/health").json()
    assert body == {"ocr": {"ready": True, "model": models.OCR_MODEL_ID},
                    "embed": {"ready": True, "model": models.EMBEDDING.id},
                    "look": {"ready": True, "model": models.LOOK.id}}


def test_every_model_is_pinned_to_a_commit():
    for model in (*models.ALL, models.LOOK):
        assert len(model.revision) == 40 and int(model.revision, 16) >= 0


def test_an_engine_that_cannot_load_leaves_the_service_up_and_not_ready():
    with client(ocr=FakeOcr(load_error=OSError("no weights"))) as c:
        assert c.get("/health").json()["ocr"]["ready"] is False
        answer = upload(c, picture())
    assert answer.status_code == 503
    assert answer.json() == {"error": "not_ready"}
    assert answer.headers["Retry-After"]


@pytest.mark.parametrize("fmt", ["PNG", "JPEG"])
def test_ocr_returns_lines_with_their_confidence_and_box(fmt):
    with client() as c:
        body = upload(c, picture(fmt)).json()
    assert body["engine"] == "paddleocr"
    assert body["model"] == models.OCR_MODEL_ID
    assert body["lines"] == [{"text": SECRET_TEXT, "confidence": 0.97, "box": [1, 2, 30, 12]}]
    assert body["truncated"] is False


def test_a_transparent_design_is_read_on_white():
    ocr = FakeOcr()
    with client(ocr=ocr) as c:
        upload(c, picture(mode="RGBA", color=(0, 0, 0, 0)))
    assert ocr.seen == [("RGB", (40, 20), (255, 255, 255))]


class ReadsWhatStandsOut:
    """A line for each square that differs from the pixel of the ground, as an engine sees only what stands out."""

    def __init__(self):
        self.grounds = []

    def load(self):
        pass

    def read(self, image):
        ground = image.getpixel((0, 0))
        self.grounds.append(ground)
        return [OcrLine(name, 0.9, box) for name, box in (("white", (2, 2, 12, 12)), ("dark", (20, 2, 30, 12)))
                if sum(abs(a - b) for a, b in zip(image.getpixel(box[:2]), ground)) > 150]


def print_file(*inks):
    """A transparent ground with a square of each ink, where ``ReadsWhatStandsOut`` looks."""
    image = Image.new("RGBA", (40, 20), (0, 0, 0, 0))
    for colour, left in inks:
        image.paste(colour + (255,), (left, 2, left + 10, 12))
    out = io.BytesIO()
    image.save(out, format="PNG")
    return out.getvalue()


WHITE_INK, DARK_INK = ((255, 255, 255), 2), ((10, 10, 10), 20)


@pytest.mark.parametrize("asked, inks, read, grounds", [
    # off, the default: white ink on a transparent ground is lost on white, as before
    (False, (WHITE_INK,), [], 1),
    (False, (WHITE_INK, DARK_INK), ["dark"], 1),
    (True, (WHITE_INK, DARK_INK), ["white", "dark"], 2),
    (True, (WHITE_INK,), ["white"], 2),
    # nothing light: one reading, no time lost
    (True, (DARK_INK,), ["dark"], 1),
])
def test_light_ink_on_a_transparent_ground_is_read_on_dark_too_when_asked(asked, inks, read, grounds):
    ocr = ReadsWhatStandsOut()
    with client(ocr=ocr, ocr_dark_copy=asked) as c:
        body = upload(c, print_file(*inks)).json()
    assert [line["text"] for line in body["lines"]] == read
    assert len(ocr.grounds) == grounds


def test_an_opaque_picture_is_read_once_and_health_says_the_dark_copy_is_on():
    ocr = FakeOcr()
    with client(ocr=ocr, ocr_dark_copy=True) as c:
        upload(c, picture())
        health = c.get("/health").json()
    assert len(ocr.seen) == 1
    assert health["ocr"]["darkCopy"] is True


@pytest.mark.parametrize("turned_box, first_try", [
    ((2, 4, 18, 10), True),
    ((2, 30, 18, 36), False),
])
def test_rotation_retry_restores_non_square_image_coordinates_and_merges_duplicates(turned_box, first_try):
    ocr = FakeOcr()
    weak = [OcrLine("tn", 0.4, (4, 2, 10, 18))]
    line = OcrLine(SECRET_TEXT, 0.98, turned_box)
    answers = [weak] + ([] if first_try else [weak]) + [[line, line]]
    sizes = []

    def read(image):
        sizes.append(image.size)
        return answers.pop(0)

    ocr.read = read
    with client(ocr=ocr, ocr_rotation_retry=True) as c:
        assert c.get("/health").json()["ocr"]["rotationRetry"] is True
        body = upload(c, picture()).json()
    assert body["lines"] == [{"text": SECRET_TEXT, "confidence": 0.98, "box": [4, 2, 10, 18]}]
    assert sizes == [(40, 20)] + [(20, 40)] * (1 if first_try else 2)


@pytest.mark.parametrize("lines", [
    [],
    [OcrLine("legible", 0.92, (4, 2, 10, 18))],
    [OcrLine("horizontal", 0.4, (4, 2, 30, 8))],
])
def test_rotation_retry_does_not_run_on_empty_confident_or_horizontal_reads(lines):
    ocr = FakeOcr(lines=lines)
    with client(ocr=ocr, ocr_rotation_retry=True) as c:
        upload(c, picture())
    assert len(ocr.seen) == 1


def test_rotation_retry_keeps_weak_observation_if_rotated_reads_do_not_cover_it():
    ocr = FakeOcr()
    answers = iter([
        [OcrLine("tn", 0.4, (4, 2, 10, 18))],
        [OcrLine("unrelated", 0.98, (2, 30, 18, 36))],
        [OcrLine("unrelated", 0.98, (2, 4, 18, 10))],
    ])
    ocr.read = lambda image: next(answers)
    with client(ocr=ocr, ocr_rotation_retry=True) as c:
        body = upload(c, picture()).json()
    assert body["lines"] == [{"text": "tn", "confidence": 0.4, "box": [4, 2, 10, 18]}]


def test_rotation_and_dark_ground_do_not_stack():
    ocr = FakeOcr(lines=[OcrLine("odd", 0.3, (4, 2, 10, 18))])
    with client(ocr=ocr, ocr_dark_copy=True, ocr_rotation_retry=True) as c:
        upload(c, print_file(WHITE_INK))
    assert len(ocr.seen) == 2


def test_too_many_lines_are_reported_as_truncated():
    lines = [OcrLine(f"line {i}", 0.5, (0, 0, 1, 1)) for i in range(limits.MAX_OCR_LINES + 1)]
    with client(ocr=FakeOcr(lines=lines)) as c:
        body = upload(c, picture()).json()
    assert len(body["lines"]) == limits.MAX_OCR_LINES
    assert body["truncated"] is True


@pytest.mark.parametrize("data, status, code", [
    (b"", 400, "empty_image"),
    (b"not a picture", 415, "unsupported_image"),
    (picture("GIF", mode="P", color=0), 415, "unsupported_image"),
    (b"\x00" * (limits.MAX_IMAGE_BYTES + 1), 413, "too_large"),
    (b"\x00" * (limits.MAX_IMAGE_REQUEST_BYTES + 1), 413, "too_large"),
], ids=["empty", "text", "gif", "image-over-limit", "request-over-limit"])
def test_ocr_refuses_what_it_must(data, status, code):
    ocr = FakeOcr()
    with client(ocr=ocr) as c:
        answer = upload(c, data)
    assert (answer.status_code, answer.json()["error"]) == (status, code)
    assert ocr.seen == []


def test_ocr_refuses_too_many_pixels_before_decoding():
    ocr = FakeOcr()
    with client(ocr=ocr) as c:
        answer = upload(c, picture(size=(5001, 5000), mode="1", color=1))
    assert (answer.status_code, answer.json()["error"]) == (413, "too_many_pixels")
    assert ocr.seen == []


def test_a_picture_is_decoded_only_in_the_turn_of_its_engine():
    ocr = FakeOcr()
    second = []
    read = ocr.read
    with client(ocr=ocr) as c:

        def while_busy(image):
            second.append(upload(c, b"not a picture"))
            return read(image)

        ocr.read = while_busy
        assert upload(c, picture()).status_code == 200
    # refused as busy before its bytes were looked at: a burst holds no decoded pictures
    assert (second[0].status_code, second[0].json()) == (503, {"error": "busy"})


def test_embed_returns_one_vector_per_text():
    with client() as c:
        body = c.post("/internal/embed", json={"texts": ["a made up title", "another one"]}).json()
    assert body["model"] == models.EMBEDDING.id
    assert body["dims"] == 384
    assert [len(vector) for vector in body["vectors"]] == [384, 384]


@pytest.mark.parametrize("payload", [
    {},
    {"texts": []},
    {"texts": [""]},
    {"texts": ["   "]},
    {"texts": [1]},
    {"texts": SECRET_TEXT},
    {"texts": [SECRET_TEXT] * (limits.MAX_TEXTS + 1)},
    {"texts": [SECRET_TEXT * 1000]},
    {"texts": [SECRET_TEXT], "extra": SECRET_TEXT},
], ids=["no-texts", "empty-list", "empty", "blank", "number", "not-a-list", "too-many", "too-long", "extra"])
def test_embed_refuses_invalid_input_without_repeating_it(payload):
    with client() as c:
        answer = c.post("/internal/embed", json=payload)
    assert answer.status_code == 422
    assert SECRET_TEXT not in answer.text


def test_a_body_that_is_not_json_is_not_repeated():
    with client() as c:
        answer = c.post("/internal/embed", content=SECRET_TEXT, headers={"Content-Type": "application/json"})
    assert answer.status_code == 422
    assert SECRET_TEXT not in answer.text


def test_a_failing_engine_logs_and_answers_without_the_input(caplog):
    failure = RuntimeError(f"cannot process {SECRET_TEXT}")
    caplog.set_level(logging.DEBUG, logger="ai-sidecar")
    with client(ocr=FakeOcr(error=failure), embedder=FakeEmbedder(error=failure)) as c:
        answers = [upload(c, picture()), c.post("/internal/embed", json={"texts": [SECRET_TEXT]})]
    for answer in answers:
        assert (answer.status_code, answer.json()) == (500, {"error": "engine_failed"})
    assert "RuntimeError" in caplog.text
    assert SECRET_TEXT not in caplog.text


@pytest.mark.parametrize("text, engines", [("", ENGINES), ("all", ENGINES), (" ALL ", ENGINES), ("ocr", ("ocr",)), ("look, ocr", ("ocr", "look"))])
def test_the_engines_of_the_setting(text, engines):
    assert engines_of(text) == engines


@pytest.mark.parametrize("text", ["ocr,text", "everything", "all,ocr"])
def test_an_unknown_engine_stops_the_start(text):
    with pytest.raises(ValueError):
        engines_of(text)


def test_an_engine_that_is_off_is_never_loaded_and_says_off():
    looker = FakeLooker(load_error=AssertionError("loaded"))
    with client(looker=looker, engines=("ocr",)) as service:
        health = service.get("/health").json()
        assert health["ocr"] == {"ready": True, "model": models.OCR_MODEL_ID}
        assert health["embed"] == {"ready": False, "model": models.EMBEDDING.id, "off": True}
        assert health["look"] == {"ready": False, "model": models.LOOK.id, "off": True}
        for answer in (service.post("/internal/look", files={"image": ("design", picture())}),
                       service.post("/internal/logo", files={"image": ("design", picture())}),
                       service.post("/internal/embed", json={"texts": ["made up words"]})):
            assert (answer.status_code, answer.json()) == (503, {"error": "off"})
            assert "retry-after" not in answer.headers
        assert service.post("/internal/ocr", files={"image": ("design", picture())}).status_code == 200
    assert looker.seen == []


def test_there_is_no_documentation_route():
    with client() as c:
        assert [c.get(path).status_code for path in ("/docs", "/redoc", "/openapi.json")] == [404, 404, 404]
