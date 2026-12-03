"""Input limits. The Java client checks the same ones before it sends (ADR-081: both sides)."""

MAX_IMAGE_BYTES = 10 * 1024 * 1024
MAX_IMAGE_PIXELS = 25_000_000
IMAGE_FORMATS = ("JPEG", "PNG")

MAX_TEXTS = 64
MAX_TEXT_CHARS = 8_000

# The largest body of any request: one image plus its multipart envelope, or the largest embed request in JSON
# (64 texts of 8,000 characters, each character at most 6 bytes when written as a \\uXXXX escape).
MAX_IMAGE_REQUEST_BYTES = MAX_IMAGE_BYTES + 64 * 1024
MAX_EMBED_REQUEST_BYTES = MAX_TEXTS * MAX_TEXT_CHARS * 6 + 64 * 1024

# Text lines one image may return; more than this is reported as truncated.
MAX_OCR_LINES = 500
