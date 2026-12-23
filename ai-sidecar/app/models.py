"""The pinned models. A revision is a Hugging Face commit, never a branch or "latest".

``download_models.py`` fetches exactly these into the image at build time; the running service reads them from disk and
has no network need.
"""

from dataclasses import dataclass


@dataclass(frozen=True)
class PinnedModel:
    repo: str
    revision: str
    directory: str
    files: tuple[str, ...]

    @property
    def id(self) -> str:
        return f"{self.repo}@{self.revision}"


# Apache-2.0
EMBEDDING = PinnedModel(
    repo="sentence-transformers/all-MiniLM-L6-v2",
    revision="1110a243fdf4706b3f48f1d95db1a4f5529b4d41",
    directory="embed",
    files=(
        "1_Pooling/config.json",
        "config.json",
        "config_sentence_transformers.json",
        "model.safetensors",
        "modules.json",
        "sentence_bert_config.json",
        "special_tokens_map.json",
        "tokenizer.json",
        "tokenizer_config.json",
        "vocab.txt",
    ),
)

# Apache-2.0
OCR_DETECTION = PinnedModel(
    repo="PaddlePaddle/PP-OCRv5_mobile_det",
    revision="0d63e78e2b680928f6b1747d76a08db6e645efb7",
    directory="ocr-det",
    files=("config.json", "inference.json", "inference.pdiparams", "inference.yml"),
)

# Apache-2.0
OCR_RECOGNITION = PinnedModel(
    repo="PaddlePaddle/en_PP-OCRv5_mobile_rec",
    revision="267c36e24c331595590fe7bd72bde2436fd286f2",
    directory="ocr-rec",
    files=("config.json", "inference.json", "inference.pdiparams", "inference.yml"),
)

ALL = (EMBEDDING, OCR_DETECTION, OCR_RECOGNITION)

# Apache-2.0 (model page, read 2026-12-22). Only its image part and the text vectors of the list are kept in the image
# (build_labels.py), so it is fetched apart from ALL.
LOOK = PinnedModel(
    repo="google/siglip2-base-patch16-256",
    revision="3f9f96cb90da5dbc758b01813f2f6f1aee24c1ab",
    directory="look",
    files=(
        "config.json",
        "model.safetensors",
        "preprocessor_config.json",
        "special_tokens_map.json",
        "tokenizer.json",
        "tokenizer.model",
        "tokenizer_config.json",
    ),
)

EMBEDDING_DIMENSIONS = 384

# the length of an image vector of LOOK
LOOK_DIMENSIONS = 768

OCR_ENGINE = "paddleocr"
OCR_MODEL_ID = f"{OCR_DETECTION.id}+{OCR_RECOGNITION.id}"
