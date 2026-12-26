"""ADR-141. Run beside measure_ocr.py with the same pinned fonts and sidecar."""
import io
import sys
from pathlib import Path

import measure_ocr as trial

trial.BRANDS[:] = ["Taylor Swift", "Pink Floyd", "Tom and Jerry", "Super Bowl", "Star Wars", "Paw Patrol"]
joined = spaced = 0
for group in trial.GROUPS:
    for index, brand in enumerate(trial.BRANDS):
        image, _ = trial.design(group, index, Path(sys.argv[1]))
        out = io.BytesIO()
        image.save(out, format="PNG")
        lines, _ = trial.read(out.getvalue())
        tokens = trial.words(lines)
        joined += brand.lower().replace(" ", "") in tokens
        spaced += brand.lower() in " ".join(tokens)
print(f"{len(trial.GROUPS) * len(trial.BRANDS)} designs, {joined} joined, {spaced} spaced")
