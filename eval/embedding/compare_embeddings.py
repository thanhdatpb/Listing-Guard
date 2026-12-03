"""Compares two 384-dimension embedding models on invented pairs of listings (ADR-081 decision 1, ADR-082 section 3).

Run inside a sidecar container that may reach Hugging Face (the second model is not in the image):

    python compare_embeddings.py

The pairs are made here from a fixed seed: 120 that are the same product listed again with small changes, and 120 that are
not (60 of them hard: the same product and audience with another design). No seller data. The text of a listing is the one
ADR-082 calls dedup-text-1: title and tags, NFC, lower case, single spaces.
"""

import random
import statistics
import unicodedata

from huggingface_hub import snapshot_download
from sentence_transformers import SentenceTransformer

MINILM = "/models/embed"
BGE = ("BAAI/bge-small-en-v1.5", "5c38ec7c405ec4b44b94cc5a9bb96e735b38267a")
THRESHOLD = 0.78

DESIGNS = ["moonlit otter", "paper lantern fox", "sleepy mountain bear", "retro sunset wave", "tiny cactus parade", "midnight garden moth",
           "grumpy morning cat", "wildflower bicycle", "cosmic noodle bowl", "lighthouse in fog", "dancing mushroom band", "old compass rose",
           "snowy pine cabin", "lemon grove picnic", "brave little rocket"]
PRODUCTS = ["t-shirt", "ceramic mug", "poster print", "hoodie", "tote bag", "sticker pack"]
AUDIENCES = ["for dad", "for teachers", "for gardeners", "for new parents", "for hikers", "for book lovers"]
COLORS = ["black", "navy", "sage green", "cream", "maroon", "heather grey"]
SYNONYMS = {"gift": "present", "for": "made for", "poster print": "wall art print", "ceramic mug": "coffee cup", "t-shirt": "tee",
            "tote bag": "shopping tote", "sticker pack": "set of stickers", "hoodie": "hooded sweatshirt"}


def listing(design, product, audience, color):
    title = f"{design.title()} {product.title()} {audience.title()}, {color.title()} Gift"
    tags = [design, f"{design} {product}", f"gift {audience}", color, product, "printed to order"]
    return title, tags


def text(title, tags):
    return " ".join(unicodedata.normalize("NFC", f"{title} {', '.join(tags)}").lower().split())


def pairs():
    random.seed(2026)
    found = []

    def pick():
        return random.choice(DESIGNS), random.choice(PRODUCTS), random.choice(AUDIENCES), random.choice(COLORS)

    for kind in ("reordered", "another colour", "synonyms", "cut short"):
        for _ in range(30):
            design, product, audience, color = pick()
            title, tags = listing(design, product, audience, color)
            if kind == "reordered":
                other = f"{color.title()} {design.title()} Gift {audience.title()} - {product.title()}", random.sample(tags, len(tags))
            elif kind == "another colour":
                other = listing(design, product, audience, random.choice([c for c in COLORS if c != color]))
            elif kind == "synonyms":
                changed = text(title, tags)
                for word, swap in SYNONYMS.items():
                    changed = changed.replace(word, swap)
                other = changed, []
            else:
                other = f"{design.title()} {product.title()}", tags[:3]
            found.append((True, kind, text(title, tags), text(*other)))
    for _ in range(60):
        design, product, audience, color = pick()
        another = random.choice([d for d in DESIGNS if d != design])
        found.append((False, "another design, same product and audience", text(*listing(design, product, audience, color)),
                      text(*listing(another, product, audience, color))))
    for _ in range(60):
        design, product, audience, color = pick()
        another = random.choice([d for d in DESIGNS if d != design])
        found.append((False, "unrelated", text(*listing(design, product, audience, color)),
                      text(*listing(another, random.choice([p for p in PRODUCTS if p != product]),
                                    random.choice([a for a in AUDIENCES if a != audience]), random.choice(COLORS)))))
    return found


def at(threshold, scores, labels):
    true = sum(1 for s, same in zip(scores, labels) if s > threshold and same)
    said = sum(1 for s in scores if s > threshold)
    precision = true / said if said else 0.0
    recall = true / sum(labels)
    f1 = 2 * precision * recall / (precision + recall) if precision + recall else 0.0
    return precision, recall, f1


def measure(name, model, found):
    left = model.encode([p[2] for p in found], normalize_embeddings=True, show_progress_bar=False)
    right = model.encode([p[3] for p in found], normalize_embeddings=True, show_progress_bar=False)
    scores = [float((a * b).sum()) for a, b in zip(left, right)]
    labels = [p[0] for p in found]
    positives = [s for s, same in zip(scores, labels) if same]
    negatives = [s for s, same in zip(scores, labels) if not same]
    auc = sum((p > n) + 0.5 * (p == n) for p in positives for n in negatives) / (len(positives) * len(negatives))
    precision, recall, f1 = at(THRESHOLD, scores, labels)
    best = max((at(t / 1000, scores, labels)[2], t / 1000) for t in range(300, 1000))
    print(f"| {name} | {auc:.4f} | {statistics.mean(positives):.3f} / {min(positives):.3f} | {statistics.mean(negatives):.3f} / {max(negatives):.3f} | "
          f"{precision:.2f} / {recall:.2f} / {f1:.2f} | {best[1]:.3f}: {best[0]:.2f} |")
    by_kind = {}
    for (same, kind, _, _), s in zip(found, scores):
        by_kind.setdefault(kind, []).append(s)
    return {kind: (statistics.mean(v), sum(s > THRESHOLD for s in v), len(v)) for kind, v in by_kind.items()}


def main():
    found = pairs()
    print(f"{len(found)} cặp, {sum(p[0] for p in found)} cặp giống.\n")
    print("| Model | AUC | Giống: trung bình / thấp nhất | Khác: trung bình / cao nhất | Ngưỡng 0,78: precision / recall / F1 | Ngưỡng tốt nhất: F1 |")
    print("| --- | --- | --- | --- | --- | --- |")
    kinds = {"all-MiniLM-L6-v2": measure("all-MiniLM-L6-v2", SentenceTransformer(MINILM, device="cpu"), found)}
    path = snapshot_download(BGE[0], revision=BGE[1], cache_dir="/tmp/hf", allow_patterns=["*.json", "*.txt", "model.safetensors", "1_Pooling/*"])
    kinds["bge-small-en-v1.5"] = measure("bge-small-en-v1.5", SentenceTransformer(path, device="cpu"), found)
    print("\n| Loại cặp | " + " | ".join(f"{name}: trung bình, trên 0,78" for name in kinds) + " |")
    print("| --- | --- | --- |")
    for kind in kinds["all-MiniLM-L6-v2"]:
        print(f"| {kind} | " + " | ".join(f"{k[kind][0]:.3f}, {k[kind][1]}/{k[kind][2]}" for k in kinds.values()) + " |")


if __name__ == "__main__":
    main()
