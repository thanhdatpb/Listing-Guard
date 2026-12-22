"""The object search with a fake model. Every picture is drawn here."""

import io
import logging
from pathlib import Path

import pytest
from fastapi.testclient import TestClient
from PIL import Image

import measure_objects
from app import limits, models, objects
from app.main import create_app, decode_image
from tests.test_api import FakeEmbedder, FakeLooker, FakeOcr, picture

LIST = objects.load_list(measure_objects.LIST_PATH)
CODES = [one.code for one in LIST]


def client(looker):
    return TestClient(create_app(FakeOcr(), FakeEmbedder(), looker, load_in_background=False))


def upload(c, data):
    return c.post("/internal/look", files={"image": ("design", data, "application/octet-stream")})


THRESHOLDS = measure_objects.read_thresholds(None, CODES)


def test_the_list_holds_the_objects_of_the_first_version_and_thirty_characters():
    assert CODES[:13] == ["smartphone", "game_controller", "sneaker", "headphones", "laptop", "wrist_watch", "camera", "car",
                          "motorcycle", "tractor", "toy_brick", "teddy_bear", "guitar"]
    characters = [one for one in LIST if one.character]
    assert len(characters) == 30 and characters == LIST[13:]
    assert characters[0].phrases == ("a drawing of Mickey Mouse", "a cartoon picture of Mickey Mouse", "the character Mickey Mouse")


def test_a_threshold_comes_from_the_operator_file_and_is_no_part_of_the_list(tmp_path):
    file = tmp_path / "thresholds.yaml"
    file.write_text("objects:\n  default: 0.2\n  guitar: 0.35\nlogos:\n  default: 0.9\n", encoding="utf-8")
    assert THRESHOLDS["guitar"] == THRESHOLDS["pikachu"] == 0.10
    given = measure_objects.read_thresholds(file, CODES)
    assert (given["guitar"], given["smartphone"], given["pikachu"]) == (0.35, 0.2, 0.2)


@pytest.mark.parametrize("text", ["objects:\n  unicorn: 0.2\n", "objects:\n  guitar: 1.5\n", "objects:\n  guitar: yes\n"])
def test_a_threshold_file_with_a_mistake_is_refused(tmp_path, text):
    file = tmp_path / "thresholds.yaml"
    file.write_text(text, encoding="utf-8")
    with pytest.raises(SystemExit):
        measure_objects.read_thresholds(file, CODES)


def test_the_java_application_holds_the_same_list():
    repository = Path(__file__).resolve().parents[2]
    copy = repository / "image-checker/src/main/resources/design-objects" / measure_objects.LIST_PATH.name
    if not copy.exists():
        pytest.skip("run from the repository")
    assert copy.read_bytes() == measure_objects.LIST_PATH.read_bytes()


def test_a_list_of_another_version_is_refused(tmp_path):
    other = tmp_path / "list.yaml"
    other.write_text("version: design-objects-1999-01\nobjects: []\n", encoding="utf-8")
    with pytest.raises(ValueError):
        objects.load_list(other)


def test_the_picture_is_scored_whole_and_in_overlapping_parts_that_cover_it():
    boxes = objects.parts(1000, 800)
    assert len(boxes) == 14
    assert boxes[0] == (0, 0, 1000, 800)
    two, three = boxes[1:5], boxes[5:]
    for grid in (two, three):
        assert min(b[0] for b in grid) == 0 and max(b[2] for b in grid) == 1000
        assert min(b[1] for b in grid) == 0 and max(b[3] for b in grid) == 800
    assert two[0][2] > two[1][0], "neighbours overlap"
    assert three[0][2] > three[1][0], "neighbours overlap"


def test_a_tiny_picture_is_scored_once_per_distinct_part():
    assert objects.parts(1, 1) == [(0, 0, 1, 1)]


def test_the_best_part_of_each_object_is_returned_with_its_box():
    answer = objects.best([(0, 0, 10, 10), (0, 0, 5, 5)], [{"car": 0.2, "guitar": 0.9}, {"car": 0.7, "guitar": 0.1}])
    assert answer == [{"code": "car", "score": 0.7, "box": [0, 0, 5, 5]},
                      {"code": "guitar", "score": 0.9, "box": [0, 0, 10, 10]}]


def test_look_answers_codes_scores_and_boxes_of_the_pinned_model_and_list():
    looker = FakeLooker(scores={"smartphone": 0.8})
    with client(looker) as c:
        body = upload(c, picture(size=(100, 100))).json()
    assert body["model"] == models.LOOK.id
    assert body["list"] == objects.LIST_VERSION
    assert body["objects"] == [{"code": "smartphone", "score": 0.8, "box": [0, 0, 100, 100]}]
    assert len(looker.seen) == 14


@pytest.mark.parametrize("data, status, code", [
    (b"", 400, "empty_image"),
    (b"not a picture", 415, "unsupported_image"),
    (picture("GIF", mode="P", color=0), 415, "unsupported_image"),
    (b"\x00" * (limits.MAX_IMAGE_REQUEST_BYTES + 1), 413, "too_large"),
    (picture(size=(5001, 5000), mode="1", color=1), 413, "too_many_pixels"),
], ids=["empty", "text", "gif", "request-over-limit", "too-many-pixels"])
def test_look_refuses_what_ocr_refuses(data, status, code):
    looker = FakeLooker()
    with client(looker) as c:
        answer = upload(c, data)
    assert (answer.status_code, answer.json()["error"]) == (status, code)
    assert looker.seen == []


def test_one_picture_is_looked_at_at_a_time():
    looker = FakeLooker()
    with client(looker) as c:
        second = []

        def while_busy():
            second.append(upload(c, picture()))

        looker.during = while_busy
        assert upload(c, picture()).status_code == 200
    assert (second[0].status_code, second[0].json()) == (503, {"error": "busy"})
    assert second[0].headers["Retry-After"]


def test_a_model_that_cannot_load_is_not_ready():
    with client(FakeLooker(load_error=OSError("no weights"))) as c:
        health = c.get("/health").json()
        assert (health["look"]["ready"], health["ocr"]["ready"]) == (False, True)
        assert upload(c, picture()).json() == {"error": "not_ready"}


def test_a_failing_model_says_nothing_about_the_picture(caplog):
    caplog.set_level(logging.DEBUG, logger="ai-sidecar")
    with client(FakeLooker(error=RuntimeError("secret otter"))) as c:
        answer = upload(c, picture())
    assert (answer.status_code, answer.json()) == (500, {"error": "engine_failed"})
    assert "secret otter" not in caplog.text


def save(path, color):
    out = io.BytesIO()
    Image.new("RGB", (30, 30), color).save(out, format="PNG")
    path.write_bytes(out.getvalue())


class ByColour(FakeLooker):
    """Calls a red picture a phone and a blue one a car."""

    def look(self, pictures):
        red, _, blue = pictures[0].getpixel((0, 0))
        of = {"smartphone": 0.9 if red else 0.0, "car": 0.9 if blue else 0.0}
        return [objects.Seen(of, self.vector(picture)) for picture in pictures]


def test_the_measure_prints_totals_only(tmp_path):
    save(tmp_path / "secret-phone.png", (255, 0, 0))
    save(tmp_path / "secret-missed.png", (0, 0, 0))
    save(tmp_path / "secret-clean.png", (0, 255, 0))
    save(tmp_path / "secret-false.png", (0, 0, 255))
    (tmp_path / "secret-broken.png").write_bytes(b"not a picture")
    (tmp_path / "labels.csv").write_text(
        "file,objects\nsecret-phone.png,smartphone\nsecret-missed.png,smartphone;guitar\nsecret-clean.png,\n"
        "secret-false.png,\nsecret-broken.png,\nsecret-gone.png,car\n../secret-outside.png,car\n", encoding="utf-8")
    labels = measure_objects.read_labels(tmp_path / "labels.csv", set(CODES))

    totals = measure_objects.measure(tmp_path, labels, LIST, THRESHOLDS, ByColour(), decode_image)
    out = io.StringIO()
    measure_objects.report(totals, out)

    assert (totals.pictures, totals.unreadable) == (4, 3)
    assert (totals.found["smartphone"], totals.missed["smartphone"], totals.missed["guitar"]) == (1, 1, 1)
    assert totals.false_flags["car"] == 1
    assert (totals.clean, totals.clean_flagged) == (2, 1)
    assert "1 of 2 (50.0%)" in out.getvalue()
    assert "objects: found 1, missed 2, false flags 1" in out.getvalue()
    assert "characters: found 0, missed 0, false flags 0" in out.getvalue()
    assert "p50" in out.getvalue() and "p95" in out.getvalue()
    assert "secret" not in out.getvalue() and str(tmp_path) not in out.getvalue()


def test_the_measure_refuses_an_unknown_object_without_repeating_the_line(tmp_path):
    (tmp_path / "labels.csv").write_text("file,objects\nsecret.png,unicorn\n", encoding="utf-8")
    with pytest.raises(SystemExit) as stopped:
        measure_objects.read_labels(tmp_path / "labels.csv", set(CODES))
    assert "line 2" in str(stopped.value) and "secret" not in str(stopped.value)


def test_percentiles_are_values_that_were_measured():
    assert measure_objects.percentile([10, 20, 30, 40], 0.5) == 20
    assert measure_objects.percentile([10, 20, 30, 40], 0.95) == 40
    assert measure_objects.percentile([7], 0.5) == 7
