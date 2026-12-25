"""The three engines. Heavy libraries are imported when an engine loads, so the tests of the HTTP layer need none of them."""

import json
from dataclasses import dataclass
from pathlib import Path
from typing import Protocol

from . import models, objects, reading

# lines are looked for on copies no longer than these on their longer side, and read from the picture as sent: 640 px read the most words of the
# sizes measured, and 960 px adds the tiny lines that 640 px misses on a large picture; where both find a line, the 640 px reading stands (ADR-136)
DETECTION_SIDES = (640, 960)


@dataclass(frozen=True)
class OcrLine:
    text: str
    confidence: float
    box: tuple[int, int, int, int]  # left, top, right, bottom in pixels of the image as sent


class OcrEngine(Protocol):
    def load(self) -> None: ...

    def read(self, image) -> list[OcrLine]:
        """``image`` is an RGB ``PIL.Image.Image`` that already passed the limits."""
        ...


class Embedder(Protocol):
    def load(self) -> None: ...

    def embed(self, texts: list[str]) -> list[list[float]]:
        """One normalised vector of ``models.EMBEDDING_DIMENSIONS`` numbers per text, in order."""
        ...


class Looker(Protocol):
    def load(self) -> None: ...

    def look(self, pictures: list) -> list[objects.Seen]:
        """For each RGB ``PIL.Image.Image``, a score between 0 and 1 per object code of the list and its normalised vector."""
        ...


# pictures the image model takes at once: 14 parts of one picture, in batches that keep the memory low
LOOK_BATCH = 7


class SiglipLooker:
    """The image part of SigLIP2 against text vectors made when the image was built (``build_labels.py``)."""

    def __init__(self, directory: Path, codes: list[str], threads: int):
        self._directory = directory
        self._codes = codes
        self._threads = threads
        self._model = None

    def load(self) -> None:
        import torch
        from transformers import SiglipImageProcessor, SiglipVisionModel

        torch.set_num_threads(self._threads)
        labels = json.loads((self._directory / "labels.json").read_text(encoding="utf-8"))
        if labels["model"] != models.LOOK.id or labels["list"] != objects.LIST_VERSION or labels["codes"] != self._codes:
            raise RuntimeError("The text vectors were built for another model or list")
        self._vectors = torch.tensor(labels["vectors"], dtype=torch.float32)
        self._code_of_vector = labels["code_of_vector"]
        self._scale = labels["logit_scale"]
        self._bias = labels["logit_bias"]
        self._processor = SiglipImageProcessor.from_pretrained(str(self._directory), local_files_only=True)
        self._model = SiglipVisionModel.from_pretrained(str(self._directory), local_files_only=True).eval()

    def look(self, pictures: list) -> list[objects.Seen]:
        import torch

        seen: list[objects.Seen] = []
        with torch.inference_mode():
            for start in range(0, len(pictures), LOOK_BATCH):
                pixels = self._processor(images=pictures[start:start + LOOK_BATCH], return_tensors="pt")
                image = torch.nn.functional.normalize(self._model(**pixels).pooler_output, dim=-1)
                probabilities = torch.sigmoid(image @ self._vectors.T * self._scale + self._bias)
                for row, vector in zip(probabilities.tolist(), image.tolist(), strict=True):
                    of_picture: dict[str, float] = {}
                    for code_index, probability in zip(self._code_of_vector, row):
                        code = self._codes[code_index]
                        of_picture[code] = max(probability, of_picture.get(code, 0.0))
                    seen.append(objects.Seen(of_picture, vector))
        return seen


class PaddleOcrEngine:
    def __init__(self, model_root: Path, threads: int):
        self._root = model_root
        self._threads = threads
        self._ocr = None

    def load(self) -> None:
        from paddleocr import PaddleOCR

        self._ocr = PaddleOCR(
            text_detection_model_name="PP-OCRv5_mobile_det",
            text_detection_model_dir=str(self._root / models.OCR_DETECTION.directory),
            text_recognition_model_name="en_PP-OCRv5_mobile_rec",
            text_recognition_model_dir=str(self._root / models.OCR_RECOGNITION.directory),
            use_doc_orientation_classify=False,
            use_doc_unwarping=False,
            use_textline_orientation=False,
            # without a limit a 25 megapixel design used all of a 3 GB memory cap
            text_det_limit_type="max",
            text_det_limit_side_len=DETECTION_SIDES[0],
            device="cpu",
            cpu_threads=self._threads,
        )

    def read(self, image) -> list[OcrLine]:
        import numpy

        # PaddleOCR takes OpenCV's channel order.
        pixels = numpy.asarray(image)[:, :, ::-1].copy()
        readings = []
        for side in DETECTION_SIDES:
            readings.append(self._read_at(pixels, side))
            if max(image.size) <= side:  # a larger copy would be the same picture
                break
        return reading.merged(readings)

    def _read_at(self, pixels, side: int) -> list[OcrLine]:
        lines: list[OcrLine] = []
        for page in self._ocr.predict(pixels, text_det_limit_side_len=side, text_det_limit_type="max"):
            for text, score, box in zip(page["rec_texts"], page["rec_scores"], page["rec_boxes"]):
                if not text.strip():
                    continue
                left, top, right, bottom = (int(value) for value in box)
                lines.append(OcrLine(text, round(float(score), 4), (left, top, right, bottom)))
        return lines


class SentenceEmbedder:
    def __init__(self, model_root: Path, threads: int):
        self._path = model_root / models.EMBEDDING.directory
        self._threads = threads
        self._model = None

    def load(self) -> None:
        import torch
        from sentence_transformers import SentenceTransformer

        torch.set_num_threads(self._threads)
        model = SentenceTransformer(str(self._path), device="cpu", local_files_only=True)
        if model.get_sentence_embedding_dimension() != models.EMBEDDING_DIMENSIONS:
            raise RuntimeError("The embedding model does not have the pinned number of dimensions")
        self._model = model

    def embed(self, texts: list[str]) -> list[list[float]]:
        vectors = self._model.encode(texts, batch_size=16, normalize_embeddings=True, show_progress_bar=False)
        return [[float(value) for value in vector] for vector in vectors]
