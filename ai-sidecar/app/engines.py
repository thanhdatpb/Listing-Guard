"""The two engines. Heavy libraries are imported when an engine loads, so the tests of the HTTP layer need none of them."""

from dataclasses import dataclass
from pathlib import Path
from typing import Protocol

from . import models

DETECTION_MAX_SIDE = 2048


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
            # lines are looked for on a copy no longer than this on its longer side and read from the picture as sent;
            # without it a 25 megapixel design used all of a 3 GB memory cap
            text_det_limit_type="max",
            text_det_limit_side_len=DETECTION_MAX_SIDE,
            device="cpu",
            cpu_threads=self._threads,
        )

    def read(self, image) -> list[OcrLine]:
        import numpy

        # PaddleOCR takes OpenCV's channel order.
        pixels = numpy.asarray(image)[:, :, ::-1].copy()
        lines: list[OcrLine] = []
        for page in self._ocr.predict(pixels):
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
