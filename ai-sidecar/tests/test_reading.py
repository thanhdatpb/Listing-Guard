from app.engines import DETECTION_SIDES, OcrLine
from app.reading import merged


def line(text: str, left: int, top: int, right: int, bottom: int, confidence: float = 0.9) -> OcrLine:
    return OcrLine(text, confidence, (left, top, right, bottom))


def test_the_smaller_copy_is_read_first_and_its_lines_stand():
    assert DETECTION_SIDES == tuple(sorted(DETECTION_SIDES))
    first = [line("COFFEE THEN CHAOS", 100, 100, 700, 180, 0.7)]
    later = [line("COFEE THEN CHAOS", 102, 98, 698, 182, 0.99)]

    assert merged([first, later]) == first


def test_a_line_only_the_later_reading_found_is_added_in_the_order_of_the_page():
    first = [line("GARDEN CLUB", 100, 100, 700, 180), line("STAY WILD", 100, 900, 700, 980)]
    tiny = line("est 2041", 300, 500, 420, 520)

    assert [found.text for found in merged([first, [tiny]])] == ["GARDEN CLUB", "est 2041", "STAY WILD"]


def test_words_of_a_line_that_stands_are_not_added_again():
    first = [line("LUCKY OTTER", 100, 100, 700, 180)]
    words = [line("LUCKY", 100, 102, 380, 178), line("OTTER", 420, 101, 700, 179)]

    assert merged([first, words]) == first


def test_one_reading_is_returned_as_it_is():
    found = [line("B", 500, 500, 600, 520), line("A", 100, 100, 200, 120)]

    assert merged([found]) == found
