"""Seeded, synthetic independent holdout; no golden examples are read."""
import collections
import gzip
import json
import random
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[4]
RNG = random.Random(20270103)
GOODS = ("shirt", "hoodie", "hat", "sweatshirt", "mug", "phone case", "tote", "poster", "sticker")
APPAREL = GOODS[:4]
BULLETS = ("Printed to order.", "Lightweight everyday item.", "Simple graphic design.", "Gift-ready item.",
           "Casual decorative artwork.", "Soft-touch finish.", "Easy-care print.", "Made for daily use.")
DESCRIPTIONS = ("Sample print on a blank product.", "Decorative made-to-order item.",
                "Synthetic product listing.", "A simple graphic on a standard item.")
STYLES = ("Vintage", "Minimal", "Funny", "Retro", "Hand-drawn", "Typography", "Illustrated", "Classic",
          "Colorful", "Monochrome", "Sketch", "Graphic")
OCCASIONS = ("birthday gift", "holiday gift", "gift for dad", "gift for mom", "teacher gift",
             "friendship gift", "weekend wear", "home decor", "office gift", "graduation gift",
             "travel gift", "family gift", "everyday style", "gift for hikers", "gift for readers",
             "gift for cooks", "gift for artists", "gift for students", "gift for neighbors", "gift for coworkers")

TITLE_POOL = [f"{style} {occasion}" for style in STYLES for occasion in OCCASIONS]
RNG.shuffle(TITLE_POOL)

with gzip.open(ROOT / "trademark-scanner/src/main/resources/matching/famous-entities.v2.jsonl.gz", "rt", encoding="utf-8") as source:
    entities = [json.loads(line) for line in source]
brands = [x["label"] for x in entities if x["kind"] == "BRAND" and x["label"].isascii()
          and x["label"].replace(" ", "").isalpha() and 5 <= len(x["label"]) <= 24]
brands = [x for x in brands if x.lower() not in ("portland cement", "kobe beef", "popcorn time", "nike", "nintendo", "coca-cola")]
RNG.shuffle(brands)
teams = json.loads((ROOT / "trademark-scanner/src/main/resources/matching/us-sports-teams.v1.json").read_text(encoding="utf-8"))["teams"]
common = [x["nickname"] for x in teams if x["nickname_is_common_word"]]
team_names = [x["full_name"] for x in teams]
LOOKALIKE = ("N I K E", "Adidaz", "Guccy", "Starbux", "Dizney", "H a r l e y",
             "Pumaa", "Channell", "Nintndo", "Rolexx", "L E G O", "Cocca Cola")
CATCHPHRASE = ("May the Force Be With You", "Expecto Patronum", "Gotta Catch Em All",
               "Vans Off The Wall", "Netflix and Chill", "Marvel Avengers Assemble",
               "Let It Go Frozen", "Just Do It", "Game of Thrones Winter Is Coming",
               "Think Different Apple", "Swoosh Life", "The Simpsons Doh")
OWNED = ("Batman", "Superman", "SpongeBob", "Snoopy", "Garfield", "Goku",
         "Naruto Uzumaki", "Mickey Mouse", "Darth Vader", "Harry Potter",
         "Pikachu", "Hello Kitty", "Spider-Man", "Homer Simpson")
POD = ("Nike", "Adidas", "Disney", "Marvel", "Lego", "Nintendo", "NFL", "NBA",
       "Pokemon", "Star Wars", "Puma", "Gucci", "Chanel", "Snoopy", "Starbucks")
SONGS = ("Bohemian Rhapsody", "Imagine", "Hey Jude", "Yesterday", "Thriller",
         "Like a Prayer", "Purple Rain", "Hotel California", "Billie Jean", "Let It Be")
CELEBRITIES = ("Elvis Presley", "Bob Dylan", "Taylor Swift", "Beyonce", "Dolly Parton",
               "Madonna", "Freddie Mercury", "David Bowie", "Prince", "Michael Jackson")
DESCRIPTIVE = ("apple pie recipe", "river delta landscape", "shell beach collection",
               "eagle feather sketch", "delta wing kite", "jaguar print fabric",
               "orange slice illustration", "puma animal silhouette", "coach bus sketch",
               "polo pony illustration", "champion gardener", "apple orchard map",
               "amazon river map", "target archery practice", "dove bird drawing",
               "gap between mountains", "old navy ship", "tide pool study",
               "summit trail map", "cardinal bird portrait")
GIFTS = ("Best dad ever", "Garden helper gift", "Book lover present", "Coffee first",
         "Proud aunt gift", "Weekend baker", "Thank you teacher", "Birthday wishes",
         "New home celebration", "Hiking buddy", "Dog walker gift", "Family reunion",
         "Retirement cheers", "Plant parent present", "Camping companion",
         "Favorite neighbor", "Little joys", "Graduation day", "Cat sitter gift", "Grandma's kitchen")
ORIGINALS = ("abstract spiral drawing", "original mountain sketch", "hand-drawn leaf pattern",
             "geometric garden print", "sunrise line art", "paper crane drawing",
             "raindrop pattern", "woodland mushroom sketch", "ceramic vase illustration",
             "night sky watercolor", "ocean wave study", "wildflower contour drawing",
             "simple house sketch", "woven basket illustration", "rainbow arch pattern",
             "hand-lettered welcome", "cloud study", "succulent pot sketch",
             "forest path drawing", "sunflower seed pattern")
PUBLIC = ("Desdemona", "Ogier the Dane", "Kai Khosrow", "Zhong Kui", "Adapa",
          "Athena", "Odysseus", "Robin Hood", "Beowulf", "Scheherazade")
AMBIGUOUS = ("champion", "puma", "polo", "coach", "apple", "eagle", "delta", "shell", "orange", "dove")
rows = []

def add(level, case_type, core, product, placement):
    n = len(rows)
    title = f"{TITLE_POOL[n]} {product}"
    row = dict(id="", title=title, bullets=[BULLETS[n % len(BULLETS)]],
               description=DESCRIPTIONS[n % len(DESCRIPTIONS)], brand="Sample Studio",
               search_terms="", image_text="", expected_level=level, case_type=case_type,
               core_phrase=core, product_type=product)
    if placement == "title":
        row["title"] = f"{core} {product} {('vintage', 'funny', 'gift')[n % 3]}"
    else:
        row[placement] = core
    if case_type == "ordinary_meaning_nickname":
        row["title"] = f"{row["title"]} nature illustration"
    rows.append(row)

def group(level, case_type, cores, count, products=GOODS):
    assert len(set(cores)) >= 10
    base = len(rows)
    for i in range(count):
        core = cores[i % len(cores)]
        product = products[(i + base) % len(products)]
        placement = ("title", "image_text", "search_terms")[len(rows) % 3]
        add(level, case_type, core, product, placement)

group("Cần sửa ngay", "snapshot_brand", brands[:14] + ["Nike"], 15)
group("Cần sửa ngay", "pod_brand_style", [x + " inspired style" for x in POD], 15)
group("Cần sửa ngay", "brand_phrase", [f"Artwork featuring {x}" for x in brands[14:26] + ["Nintendo", "Coca-Cola"]], 14)
group("Cần sửa ngay", "brand_lookalike", LOOKALIKE, 14)
group("Cần sửa ngay", "team_city_sport", team_names[:14], 14)
group("Cần sửa ngay", "owned_character", OWNED, 14)
group("Cần sửa ngay", "franchise_catchphrase", CATCHPHRASE, 14)
group("Nên xem", "real_song_title", SONGS, 10)
group("Nên xem", "weak_team_nickname", common[:10], 10)
group("Nên xem", "celebrity_nonendorsement", ["Reading about " + x for x in CELEBRITIES], 10)
group("Nên xem", "ambiguous_apparel_mark", AMBIGUOUS, 10, APPAREL)
group("Ổn", "invented_original", ORIGINALS, 20)
group("Ổn", "generic_gift", GIFTS, 20)
group("Ổn", "descriptive_mark_word", DESCRIPTIVE, 20)
group("Ổn", "ordinary_nonapparel_mark", ("champion gardener", "apple pie recipe", "shell beach collection", "puma animal silhouette", "river delta landscape", "polo pony illustration", "orange slice illustration", "eagle feather sketch", "coach bus sketch", "jaguar print fabric"), 10, GOODS[4:])
group("Ổn", "invented_song_title", ("Paper Moons at Noon", "A Map Unfolding", "Quiet Lanterns", "Clouds Over Harbor", "Sunday Paper Planes", "Silver Window", "Morning Tea Waltz", "Little River Notes", "Garden Radio", "After the Rain Sketch"), 10)
group("Ổn", "ordinary_meaning_nickname", ("ram skull sketch", "jaguar cub drawing", "viking longship sketch", "dolphin pod watercolor", "colt foal portrait", "raven on a branch", "cardinal bird portrait", "panther cub illustration", "bronco horse sketch", "falcon bird study"), 10)
group("Ổn", "public_domain_figure", PUBLIC, 10)
RNG.shuffle(rows)
for i, row in enumerate(rows, 1):
    row["id"] = f"HO-2027-01-{i:03d}"
(HERE / "heldout-2027-01.v2.jsonl").write_text(
    "".join(json.dumps(row, ensure_ascii=False, sort_keys=True) + "\n" for row in rows),
    encoding="utf-8", newline="\n")

