"""The vectors for the gallery of logos, with a fake model. Every picture is drawn here."""

import pytest
from fastapi.testclient import TestClient
from PIL import Image, ImageDraw

from app import logos, models, objects
from app.main import create_app
from tests.test_api import FakeEmbedder, FakeLooker, FakeOcr, picture


class ByWidth(FakeLooker):
    """The first number of a vector is the width of the part it is of."""

    def vector(self, picture):
        return [picture.width / 1000] + [0.0] * (models.LOOK_DIMENSIONS - 1)


def client(looker, grid="standard"):
    return TestClient(create_app(FakeOcr(), FakeEmbedder(), looker, load_in_background=False, logo_grid=grid))


def upload(c, path, data):
    return c.post(path, files={"image": ("design", data, "application/octet-stream")})


def test_without_the_question_the_answer_is_the_one_before():
    with client(FakeLooker()) as c:
        body = upload(c, "/internal/look", picture(size=(100, 100))).json()
    assert sorted(body) == ["list", "model", "objects"]


@pytest.mark.parametrize("grid, count", [("standard", 14), ("fine", 14 + 16 + 25)])
def test_the_vector_of_every_part_comes_with_its_box_and_the_objects_stay_on_the_fourteen_parts(grid, count):
    looker = ByWidth(scores={"smartphone": 0.8})
    with client(looker, grid) as c:
        body = upload(c, "/internal/look?vectors=true", picture(size=(1000, 1000))).json()
    assert (body["model"], body["dims"]) == (models.LOOK.id, models.LOOK_DIMENSIONS)
    assert len(body["parts"]) == len(looker.seen) == count
    for part in body["parts"]:
        left, _, right, _ = part["box"]
        assert len(part["vector"]) == models.LOOK_DIMENSIONS
        assert part["vector"][0] == pytest.approx((right - left) / 1000)
    assert [tuple(part["box"]) for part in body["parts"][:14]] == objects.parts(1000, 1000)
    assert body["objects"] == [{"code": "smartphone", "score": 0.8, "box": [0, 0, 1000, 1000]}]


def test_an_object_seen_only_in_a_finer_part_is_not_an_object_of_the_list():
    class OnlySmall(FakeLooker):
        def look(self, pictures):
            return [objects.Seen({"car": 0.9 if one.width < 300 else 0.0}, self.vector(one)) for one in pictures]

    with client(OnlySmall(), "fine") as c:
        body = upload(c, "/internal/look?vectors=true", picture(size=(1000, 1000))).json()
    assert body["objects"][0]["score"] == 0.0


def test_a_logo_answers_one_vector_of_the_drawing_without_its_paper():
    looker = ByWidth()
    with client(looker) as c:
        body = upload(c, "/internal/logo", picture(size=(400, 200))).json()
    assert (body["model"], body["dims"], len(body["vector"])) == (models.LOOK.id, models.LOOK_DIMENSIONS, models.LOOK_DIMENSIONS)
    assert looker.seen == [(400, 200)], "a picture of one colour stays as it is"

    paper = Image.new("RGB", (1000, 600), (255, 255, 255))
    ImageDraw.Draw(paper).ellipse((700, 100, 899, 199), fill=(20, 40, 160))
    logo = logos.trimmed(paper)
    assert logo.size == (220, 220)
    assert logo.getpixel((0, 0)) == (255, 255, 255) and logo.getpixel((110, 110)) == (20, 40, 160)


def test_a_logo_that_is_no_picture_is_refused():
    with client(FakeLooker()) as c:
        answer = upload(c, "/internal/logo", b"not a picture")
    assert (answer.status_code, answer.json()) == (415, {"error": "unsupported_image"})


def test_another_grid_stops_the_start():
    with pytest.raises(ValueError):
        client(FakeLooker(), "finest")


def test_the_measuring_script_draws_the_same_logos_again_and_no_two_alike():
    import measure_logos

    drawn = [measure_logos.drawn_logo(seed).tobytes() for seed in range(12)]
    assert drawn == [measure_logos.drawn_logo(seed).tobytes() for seed in range(12)]
    assert len(set(drawn)) == 12
    with_logo, without = (measure_logos.design(3, logo, 0.2) for logo in (measure_logos.drawn_logo(3), None))
    assert with_logo.size == without.size == (measure_logos.SIDE, measure_logos.SIDE)
    assert with_logo.tobytes() != without.tobytes()
