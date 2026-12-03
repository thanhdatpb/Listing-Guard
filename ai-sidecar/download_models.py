"""Build-time only: fetches the pinned revisions of ``app.models`` into the image."""

import sys
from pathlib import Path

from huggingface_hub import hf_hub_download

from app import models


def main(root: Path) -> None:
    for model in models.ALL:
        target = root / model.directory
        for name in model.files:
            hf_hub_download(repo_id=model.repo, filename=name, revision=model.revision, local_dir=target)
        print(f"downloaded {model.id}")


if __name__ == "__main__":
    main(Path(sys.argv[1]))
