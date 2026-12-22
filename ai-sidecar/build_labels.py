"""Build-time only (ADR-112): turns the phrases of the list into text vectors with the text part of the pinned look model,
and keeps only the image part of the model, so that the running service never runs or holds the text part.

    python build_labels.py <downloaded model> <target> <list.yaml>

It checks on a made-up picture that "image part times stored vectors" gives what the whole model gives, and fails the
build when it does not.
"""

import json
import sys
from pathlib import Path

import torch
from PIL import Image, ImageDraw
from transformers import AutoTokenizer, SiglipImageProcessor, SiglipModel, SiglipVisionModel

from app import models, objects

# the model was trained with text padded to this length (its model page)
TEXT_LENGTH = 64


def made_up_picture() -> Image.Image:
    picture = Image.new("RGB", (320, 320), "white")
    draw = ImageDraw.Draw(picture)
    draw.rounded_rectangle((100, 40, 220, 280), radius=20, fill="black")
    draw.rectangle((110, 60, 210, 250), fill="skyblue")
    return picture


def main(source: Path, target: Path, list_path: Path) -> None:
    listed = objects.load_list(list_path)
    phrases = [phrase.lower() for one in listed for phrase in one.phrases]
    code_of_vector = [index for index, one in enumerate(listed) for _ in one.phrases]

    model = SiglipModel.from_pretrained(str(source), local_files_only=True).eval()
    processor = SiglipImageProcessor.from_pretrained(str(source), local_files_only=True)
    tokenizer = AutoTokenizer.from_pretrained(str(source), local_files_only=True)
    tokens = tokenizer(phrases, padding="max_length", max_length=TEXT_LENGTH, truncation=True, return_tensors="pt")
    pixels = processor(images=[made_up_picture()], return_tensors="pt")
    with torch.inference_mode():
        vectors = torch.nn.functional.normalize(model.get_text_features(**tokens), dim=-1)
        whole = model(**tokens, **pixels).logits_per_image
    scale = float(model.logit_scale.detach().exp())
    bias = float(model.logit_bias.detach())

    target.mkdir(parents=True, exist_ok=True)
    SiglipVisionModel.from_pretrained(str(source), local_files_only=True).save_pretrained(target)
    processor.save_pretrained(target)
    (target / "labels.json").write_text(json.dumps({
        "model": models.LOOK.id,
        "list": objects.LIST_VERSION,
        "codes": [one.code for one in listed],
        "code_of_vector": code_of_vector,
        "vectors": vectors.tolist(),
        "logit_scale": scale,
        "logit_bias": bias,
    }), encoding="utf-8")

    with torch.inference_mode():
        kept = SiglipVisionModel.from_pretrained(str(target), local_files_only=True).eval()
        image = torch.nn.functional.normalize(kept(**pixels).pooler_output, dim=-1)
        apart = image @ vectors.T * scale + bias
    if not torch.allclose(apart, whole, atol=1e-3):
        raise SystemExit("The image part and the stored vectors do not give what the whole model gives")
    print(f"text vectors of {len(listed)} objects ({len(phrases)} phrases) made with {models.LOOK.id}")


if __name__ == "__main__":
    main(Path(sys.argv[1]), Path(sys.argv[2]), Path(sys.argv[3]))
