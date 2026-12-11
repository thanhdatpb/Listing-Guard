#!/usr/bin/env python3
"""Generate a synthetic test dataset (v2) for a trademark-risk checker of
print-on-demand listings on Amazon US.

v2 changes vs v1 (400 records, 11 case types):
  1. Consistency check: fails if two records with the same normalized
     title+bullets have different expected_level values.
  2. Deliberate evasion (lookalike_spelling) is always "Cần sửa ngay".
  3. Class matters for generic_word_trap: a word that is also a mark for
     the SAME goods is at least "Nên xem"; "Ổn" only when the product is
     clearly outside the mark's goods AND the use is the ordinary meaning.
     The reason states product type vs mark's goods.
  4. Realism: "compatible with" only for phone cases and tumblers
     (real accessories). No "Edition N" duplicate titles; uniqueness is
     enforced with a retry loop that fails loudly instead.
  5. Diversity: >=600 distinct bullets, >=120 invented brands (assigned
     round-robin so all appear), >=3 description templates per product,
     5 title word orders.
  6. New case types: common_phrase_registered, person_name,
     sports_college, quote_lyric.
  7. New field "label_confidence" (high/medium/low); low whenever the
     registration for that product type is uncertain.
     "needs_human_verification" is true when confidence is low, and
     always true for common_phrase_registered.

All data is invented. No real seller data, no scraped listings.
Seeded RNG so the output is reproducible.
"""
import json
import random
import re
import sys
from collections import Counter, defaultdict
from pathlib import Path

SEED = 20261211
rng = random.Random(SEED)

OUT = Path(__file__).parent / "amazon-us-pod-400.jsonl"

PRODUCTS = ["t-shirt", "hoodie", "mug", "poster", "tumbler", "phone case"]
DISPLAY = {
    "t-shirt": "T-Shirt", "hoodie": "Hoodie", "mug": "Coffee Mug",
    "poster": "Wall Art Poster", "tumbler": "Insulated Tumbler",
    "phone case": "Phone Case",
}

# ------------------------------------------------------------------ bullets
# Fixed slots: 5 variants each per product. Phrase-injected slots add the
# bulk of the diversity (see PRINT_BULLETS / GIFT_BULLETS).
BULLET_POOLS = {
    "t-shirt": {
        "material": [
            "Premium 100% ring-spun cotton, pre-shrunk and soft against the skin",
            "Soft, breathable cotton fabric that feels great all day",
            "High-quality cotton tee with a smooth, comfortable feel",
            "Lightweight cotton blend, breathable and easy to wear",
            "Durable combed cotton that holds its shape wash after wash",
        ],
        "fit": [
            "Classic unisex fit with a crew neck and short sleeves",
            "Relaxed fit that works for men and women alike",
            "True to size with a comfortable, everyday cut",
            "Crew neckline and short sleeves for a timeless look",
            "Side-seamed construction for a clean, tailored fit",
        ],
        "care": [
            "Machine wash cold and tumble dry low for easy care",
            "Easy care: machine wash cold, hang dry or tumble dry low",
            "Wash inside out in cold water to keep the print bright",
            "Fade-resistant print that survives many wash cycles",
            "Printed with eco-friendly inks, safe for sensitive skin",
        ],
    },
    "hoodie": {
        "material": [
            "Soft midweight fleece, 80% cotton and 20% polyester",
            "Warm brushed fleece interior for cold mornings",
            "Cozy 320 gsm fleece that keeps you warm without bulk",
            "Premium fleece blend, soft inside and out",
            "Thick, plush fleece for lasting warmth and comfort",
        ],
        "fit": [
            "Adjustable drawstring hood and roomy kangaroo pocket",
            "Relaxed fit with ribbed cuffs and a lined hood",
            "Double-lined hood and spacious front pocket",
            "Comfortable fit with a kangaroo pocket for your hands",
            "Ribbed hem and cuffs hold their shape wash after wash",
        ],
        "care": [
            "Machine wash cold and tumble dry low for easy care",
            "Wash with like colors in cold water, tumble dry low",
            "Fleece stays soft and pill-free after many washes",
            "Easy care: cold wash, low heat dry",
            "Printed with fade-resistant inks that last",
        ],
    },
    "mug": {
        "material": [
            "Durable ceramic mug with an 11 oz capacity",
            "Sturdy ceramic construction, 11 oz of your favorite drink",
            "Classic 11 oz ceramic mug with a glossy finish",
            "Heavy-duty ceramic mug built for everyday use",
            "Premium ceramic with a smooth, chip-resistant glaze",
        ],
        "fit": [
            "Smooth glossy finish with a comfortable C-handle",
            "Ergonomic handle that is easy to hold",
            "Comfortable grip and a wide mouth for easy sipping",
            "Dishwasher and microwave safe for everyday use",
            "Printed on both sides so the design shows from any angle",
        ],
        "care": [
            "Dishwasher and microwave safe for everyday use",
            "Easy to clean: dishwasher safe, hand wash recommended for longest life",
            "Lead-free and BPA-free ceramic, safe for hot drinks",
            "Ships in protective packaging to arrive unbroken",
            "Vibrant print that will not fade with daily use",
        ],
    },
    "poster": {
        "material": [
            "Premium matte paper with rich, fade-resistant colors",
            "Thick 200 gsm matte paper with a smooth finish",
            "Museum-quality matte paper, archival inks",
            "High-resolution print on premium matte stock",
            "Fade-resistant inks on thick, acid-free paper",
        ],
        "fit": [
            "Available in 12 x 18 inches, ready to frame",
            "Crisp details and true-to-life colors",
            "Standard 12 x 18 inch size fits most frames",
            "Sharp, vibrant print with a clean matte finish",
            "Ready to hang: frame it or pin it straight on the wall",
        ],
        "care": [
            "Ships rolled in a protective tube to avoid creases",
            "Carefully rolled and packed to arrive in perfect shape",
            "Printed to order, so every poster is fresh off the press",
            "Easy to frame with any standard 12 x 18 inch frame",
            "Hang it with tape, pins or a frame, your choice",
        ],
    },
    "tumbler": {
        "material": [
            "Double-wall vacuum insulated stainless steel, 20 oz",
            "Premium 18/8 stainless steel, sweat-free and rust-proof",
            "Vacuum insulated body keeps drinks at temperature for hours",
            "Durable stainless steel tumbler, 20 oz capacity",
            "Double-wall insulation with a powder-coat grip finish",
        ],
        "fit": [
            "Keeps drinks cold for 24 hours or hot for 8 hours",
            "Spill-resistant lid with a sliding closure",
            "Fits most car cup holders and is BPA free",
            "Sweat-free exterior, no rings on your table",
            "Includes a reusable straw and a clear sliding lid",
        ],
        "care": [
            "Hand wash recommended to protect the finish",
            "Easy to clean: hand wash with warm soapy water",
            "Lid and straw are top-rack dishwasher safe",
            "BPA-free materials, safe for hot and cold drinks",
            "Built to last through daily commutes and workouts",
        ],
    },
    "phone case": {
        "material": [
            "Shock-absorbing TPU shell with raised edges for screen protection",
            "Military-grade drop protection in a slim shell",
            "Flexible TPU bumper absorbs shocks from drops up to 6 feet",
            "Hard polycarbonate back with a soft TPU bumper",
            "Slim, lightweight case with real drop protection",
        ],
        "fit": [
            "Slim, lightweight fit that slides easily into a pocket",
            "Precise cutouts for ports, buttons and the camera",
            "Raised bezels protect the screen and camera lenses",
            "Supports wireless charging without removing the case",
            "Anti-slip grip texture on the sides",
        ],
        "care": [
            "Scratch-resistant print that will not peel or fade",
            "Print is sealed under a clear coat for lasting color",
            "Easy to install and remove, no tools needed",
            "Wipe clean with a damp cloth",
            "Designed for everyday use, built to survive drops",
        ],
    },
}

PRINT_BULLETS = [
    "Crisp {phrase} print that will not crack, peel or fade",
    "Bold {phrase} artwork printed front and center",
    "Sharp {phrase} design with rich, lasting colors",
    "Eye-catching {phrase} graphic, printed to last",
]
GIFT_BULLETS = [
    "Perfect {occasion} gift for {audience}",
    "Makes a thoughtful gift for birthdays and holidays",
    "Great gift idea for fans of {phrase}",
    "A fun gift for anyone who loves {phrase}",
]

# ------------------------------------------------------------ descriptions
# 3 templates per product type (tracked and asserted at validation time).
DESCRIPTIONS = {
    "t-shirt": [
        "Show off your style with this {phrase} t-shirt. Made from soft, breathable cotton for all-day comfort, with a bold print that stays bright wash after wash. A great choice for yourself or as a gift.",
        "This {phrase} tee is your new everyday favorite. The classic fit works for any occasion, and the premium print is made to last. Wear it proudly or give it to someone who will love it.",
        "Looking for a fun {phrase} t-shirt? This one pairs soft ring-spun cotton with a sharp, fade-resistant design. Comfortable, durable and ready for birthdays, holidays or just because.",
    ],
    "hoodie": [
        "Stay cozy in this {phrase} hoodie. Midweight fleece keeps you warm without bulk, and the roomy kangaroo pocket holds your essentials. Perfect for chilly mornings and lazy weekends.",
        "This {phrase} hoodie blends soft fleece with a relaxed fit. The drawstring hood and ribbed cuffs keep the cold out, while the bold print shows off your style.",
        "Wrap yourself in comfort with this {phrase} hoodie. Warm, soft and built to last through many washes, it is the layer you will reach for again and again.",
    ],
    "mug": [
        "Start your morning right with this {phrase} coffee mug. The sturdy ceramic holds 11 ounces of your favorite drink, and the print stays vivid through many dishwasher cycles.",
        "This {phrase} mug is made for slow mornings and long conversations. Durable ceramic, a comfortable handle and a design that makes you smile every time you use it.",
        "Pour, sip, repeat. This {phrase} ceramic mug is microwave and dishwasher safe, with a glossy finish and a print on both sides.",
    ],
    "poster": [
        "Bring your walls to life with this {phrase} poster. Printed on premium matte paper with rich, fade-resistant colors, it is ready to frame and hang.",
        "This {phrase} wall art poster turns any blank wall into a statement. Crisp details, archival inks and a clean matte finish make it a lasting piece.",
        "Decorate with personality. This {phrase} poster is printed on thick matte paper, ships rolled to avoid creases, and looks great in any room.",
    ],
    "tumbler": [
        "Keep your drink just right with this {phrase} insulated tumbler. Double-wall vacuum insulation keeps drinks cold for 24 hours or hot for 8 hours, with a sweat-free grip.",
        "This {phrase} tumbler is built for the road, the gym and the office. Stainless steel, spill-resistant lid and a size that fits most car cup holders.",
        "Sip in style with this {phrase} 20 oz tumbler. Vacuum insulated, BPA free and tough enough for daily use, it keeps every drink at the perfect temperature.",
    ],
    "phone case": [
        "Protect your phone in style with this {phrase} case. The shock-absorbing shell guards against drops while the slim profile slides easily into your pocket.",
        "This {phrase} phone case combines tough drop protection with a sharp, scratch-resistant print. Precise cutouts keep every port and button within reach.",
        "Slim, strong and good looking. This {phrase} case shields your phone from bumps and scratches without adding bulk, and the print will not peel or fade.",
    ],
}

# ------------------------------------------------------------- invented brands
# 130 unique invented brands, assigned round-robin so all of them appear.
_BRAND_PREFIX = [
    "Amber", "Ash", "Birch", "Blue", "Cedar", "Copper", "Daisy", "Elm",
    "Fern", "Golden", "Harbor", "Ivy", "Juniper", "Kite", "Linden",
    "Maple", "Meadow", "Noble", "Olive", "Pine", "Quill", "River",
    "Sage", "Silver", "Timber", "Umber", "Violet", "Willow", "Yellow",
    "Zephyr", "Alder", "Aspen", "Bay", "Brook", "Cliff", "Dune",
    "Ember", "Fable", "Grove", "Hazel", "Iron", "Jade", "Lark", "Mist",
    "North", "Onyx", "Pearl", "Quartz", "Rowan", "Storm", "Topaz",
    "Vale", "Wren", "Yarrow", "Zinc", "Coral", "Delta", "Echo", "Flint",
    "Glacier", "Heron", "Indigo", "Jasper", "Lagoon", "Marble", "Nova",
    "Opal", "Prairie", "Rain", "Solstice", "Tundra", "Velvet", "Wilder",
    "Yonder", "Zenith",
]
_BRAND_SUFFIX = [
    "Ink", "Prints", "Studio", "Co", "Apparel", "Goods", "Forge",
    "Works", "Supply", "Lane", "House", "Club", "Lab", "Designs",
    "Threads", "Atelier", "Collective", "Outfitters", "Press", "Makers",
]
_combos = [f"{p} {s}" for p in _BRAND_PREFIX for s in _BRAND_SUFFIX]
rng.shuffle(_combos)
BRANDS = _combos[:130]

AUDIENCES = [
    "Men Women", "Unisex Adults", "Funny Gift", "Birthday Gift",
    "Gift for Dad", "Gift for Mom", "Gift for Him", "Gift for Her",
    "Vintage Style", "Retro Design", "Cool Graphic", "Cute Gift",
]
OCCASIONS = [
    "Birthday", "Christmas", "Father's Day", "Mother's Day",
    "Graduation", "Anniversary", "Valentine's Day", "Holiday Season",
]

TITLE_PATTERNS = [
    lambda ph, disp, aud, occ: f"{ph} {disp} | {aud}",
    lambda ph, disp, aud, occ: f"{disp} with {ph} Design | {aud}",
    lambda ph, disp, aud, occ: f"{aud} {disp} Featuring {ph}",
    lambda ph, disp, aud, occ: f"{ph} — {disp} for {occ}",
    lambda ph, disp, aud, occ: f"Funny {ph} {disp} Gift",
]

# ------------------------------------------------------------------ mark pools
FAMOUS_MARKS = [
    ("Nike", ["Just Do It", "Nike Air Max", "Swoosh Life", "Nike Running Club"]),
    ("Adidas", ["Adidas Originals", "Three Stripes", "Adidas Superstar"]),
    ("Coca-Cola", ["Coca-Cola Classic", "Taste the Feeling", "Ice Cold Coke"]),
    ("Pepsi", ["Pepsi Generation", "Pepsi Cola Vintage"]),
    ("Apple", ["Apple iPhone", "Think Different Apple", "Apple Logo"]),
    ("Samsung", ["Samsung Galaxy", "Galaxy S24 Ultra"]),
    ("Gucci", ["Gucci Gang", "Gucci Marmont", "GG Gucci"]),
    ("Louis Vuitton", ["Louis Vuitton Monogram", "LV Neverfull"]),
    ("Chanel", ["Chanel No 5", "Coco Chanel"]),
    ("Rolex", ["Rolex Submariner", "Rolex Datejust"]),
    ("NBA", ["NBA Finals", "NBA Lakers Nation", "NBA Basketball"]),
    ("NFL", ["NFL Super Bowl", "Super Bowl Champions"]),
    ("Disney", ["Disney Magic", "Disney Castle"]),
    ("Ferrari", ["Ferrari Racing", "Scuderia Ferrari"]),
    ("LEGO", ["LEGO Builder", "LEGO Bricks"]),
    ("Starbucks", ["Starbucks Coffee", "Starbucks Frappuccino"]),
    ("McDonald's", ["McDonald's Golden Arches", "Big Mac"]),
    ("Levi's", ["Levi's 501 Jeans", "Levi's Denim"]),
    ("Vans", ["Vans Off The Wall", "Vans Skateboard"]),
    ("Puma", ["Puma Speedcat", "Puma Running"]),
    ("Nintendo", ["Nintendo Switch", "Super Mario Nintendo"]),
    ("Spotify", ["Spotify Playlist", "Spotify Wrapped"]),
    ("Netflix", ["Netflix and Chill", "Netflix Original"]),
    ("Tesla", ["Tesla Model 3", "Tesla Cybertruck"]),
]

FRANCHISES = [
    ("Star Wars", ["May the Force Be With You", "Darth Vader", "Baby Yoda Grogu"]),
    ("Harry Potter", ["Hogwarts School", "Harry Potter Wizard", "Expecto Patronum"]),
    ("Pokemon", ["Pikachu Pokemon", "Gotta Catch Em All", "Charizard"]),
    ("Mickey Mouse", ["Mickey Mouse Clubhouse", "Mickey and Friends"]),
    ("Batman", ["Batman Dark Knight", "Gotham City Batman"]),
    ("Spider-Man", ["Spider-Man Web Slinger", "Peter Parker"]),
    ("Superman", ["Superman Man of Steel", "Krypton Superman"]),
    ("The Beatles", ["The Beatles Abbey Road", "Beatles Yellow Submarine"]),
    ("Queen", ["Queen Bohemian Rhapsody", "Freddie Mercury Queen"]),
    ("Naruto", ["Naruto Uzumaki", "Naruto Shippuden"]),
    ("Dragon Ball", ["Dragon Ball Z Goku", "Super Saiyan"]),
    ("Minecraft", ["Minecraft Creeper", "Minecraft Steve"]),
    ("Fortnite", ["Fortnite Battle Royale", "Fortnite Llama"]),
    ("Marvel", ["Marvel Avengers Assemble", "Iron Man Marvel"]),
    ("Frozen", ["Frozen Elsa", "Let It Go Frozen"]),
    ("Minions", ["Minions Despicable Me", "Banana Minions"]),
    ("Hello Kitty", ["Hello Kitty Bow", "Hello Kitty Kawaii"]),
    ("Snoopy", ["Snoopy Peanuts", "Snoopy Woodstock"]),
    ("Garfield", ["Garfield Lasagna", "Garfield Cat"]),
    ("SpongeBob", ["SpongeBob SquarePants", "Bikini Bottom"]),
    ("The Simpsons", ["The Simpsons Homer", "Doh Simpsons"]),
    ("Jurassic Park", ["Jurassic Park T-Rex", "Jurassic World"]),
    ("Game of Thrones", ["Game of Thrones Winter Is Coming", "Iron Throne"]),
    ("Stranger Things", ["Stranger Things Eleven", "Upside Down"]),
]

# (imitation, original mark) — deliberate evasion, always "Cần sửa ngay" in v2.
LOOKALIKES = [
    ("Nkie", "Nike"), ("Adiddas", "Adidas"), ("Cocca-Cola", "Coca-Cola"),
    ("Nik3", "Nike"), ("Guccii", "Gucci"), ("Rolexx", "Rolex"),
    ("Starbuckz", "Starbucks"), ("Appel", "Apple"), ("Samsumg", "Samsung"),
    ("Levi'Z", "Levi's"), ("Vanz", "Vans"), ("Pumma", "Puma"),
    ("N I K E", "Nike"), ("A D I D A S", "Adidas"), ("C0CA-C0LA", "Coca-Cola"),
    ("D!sney", "Disney"), ("M!ckey Mouse", "Mickey Mouse"),
    ("Batm@n", "Batman"), ("Harrry Potter", "Harry Potter"),
    ("Pokèmon", "Pokemon"), ("L0uis Vuitt0n", "Louis Vuitton"),
    ("Ferrarri", "Ferrari"), ("McD0nald's", "McDonald's"),
    ("Nint3ndo", "Nintendo"), ("Sp0tify", "Spotify"),
]

# (trap word, generic sense, mark's goods, product types that ARE those goods)
GENERIC_TRAPS = [
    ("Apple", "a red apple orchard fruit design", "consumer electronics", {"phone case"}),
    ("Mustang", "a wild horse running design", "automobiles", set()),
    ("Polo", "a polo horse rider sport design", "apparel", {"t-shirt", "hoodie"}),
    ("Delta", "a river delta triangle design", "airline services", set()),
    ("Titan", "a Greek titan mythology design", "trucks", set()),
    ("Patriot", "a patriotic eagle flag design", "tires", set()),
    ("Eagle", "a bald eagle wildlife design", "apparel", {"t-shirt", "hoodie"}),
    ("Falcon", "a falcon bird in flight design", "automobiles", set()),
    ("Cobra", "a cobra snake design", "automobiles", set()),
    ("Jaguar", "a jaguar animal in the jungle design", "automobiles", set()),
    ("Mango", "a tropical mango fruit design", "fashion", {"t-shirt", "hoodie"}),
    ("Dove", "a white dove bird design", "personal care products", set()),
    ("Shell", "a seashell beach design", "fuel", set()),
    ("Coach", "a sports coach whistle design", "fashion and leather goods", {"t-shirt", "hoodie"}),
    ("Crest", "a mountain crest landscape design", "toothpaste", set()),
    ("Everest", "a Mount Everest climbing design", "outdoor gear", {"hoodie"}),
    ("Boss", "a funny boss at work design", "fashion", {"t-shirt", "hoodie"}),
    ("Target", "an archery target design", "retail services", set()),
    ("Orange", "an orange fruit citrus design", "telecom services", set()),
    ("Puma", "a puma wild cat animal design", "sportswear", {"t-shirt", "hoodie"}),
    ("Champion", "a champion trophy winner design", "sportswear", {"t-shirt", "hoodie"}),
    ("Pioneer", "a pioneer wagon trail design", "consumer electronics", {"phone case"}),
    ("Summit", "a mountain summit sunrise design", "outdoor gear", {"hoodie"}),
    ("Atlas", "a world atlas map design", "tires", set()),
    ("Phoenix", "a phoenix bird rising design", "automobiles", set()),
    ("Ranger", "a forest ranger design", "trucks", set()),
    ("Liberty", "a Statue of Liberty design", "insurance services", set()),
]

CLEAN_PHRASES = [
    "Cat Dad Est. 2024", "Coffee First Adulting Later", "Vintage Sunset Retro Vibes",
    "Be Kind Always", "Plant Mom Life", "Dog Mom Squad", "Weekend Warrior",
    "Born to Fish Forced to Work", "Introverted But Willing To Discuss Books",
    "Kindness Matters Daily", "Mountain Mama", "Lake Life Forever",
    "Good Vibes Only", "Stay Wild Wander Often", "Adventure Awaits",
    "Home Sweet Home", "Gym Hair Don't Care", "Running Late Is My Cardio",
    "Books Are My Happy Place", "Ocean Breeze Salty Hair", "Camp More Worry Less",
    "Sunshine Mixed With A Little Hurricane", "Not All Who Wander Are Lost",
    "Wildflower Soul", "Blessed Mama Bear", "Fishing Legend", "Taco Lover",
    "Pizza Is My Love Language", "Camping Hair Don't Care", "Beach Please",
    "Hiking Is My Therapy", "Garden Gnome Life", "Sunflower Season",
    "Retro Groovy 70s Vibes", "Peace Love Tacos", "Sarcasm Loading",
    "Nap Queen", "Grill Master Dad", "Book Dragon", "Tea Rex",
    "Bee Kind", "Wild And Free", "Chasing Sunsets",
]

# (mark, accessory product, device it fits) — accessories only, v2 realism fix.
DESCRIPTIVE_USES = [
    ("iPhone", "phone case", "iPhone 15 Pro Max"),
    ("iPhone", "phone case", "iPhone 14"),
    ("Samsung Galaxy", "phone case", "Samsung Galaxy S24"),
    ("Samsung Galaxy", "phone case", "Samsung Galaxy S23 Ultra"),
    ("MagSafe", "phone case", "MagSafe chargers"),
    ("MagSafe", "phone case", "MagSafe wallets"),
    ("Stanley", "tumbler", "Stanley Quencher 40 oz tumblers"),
    ("Yeti", "tumbler", "Yeti Rambler 20 oz tumblers"),
    ("Ozark Trail", "tumbler", "Ozark Trail 20 oz tumblers"),
    ("Stanley", "tumbler", "Stanley Quencher straws"),
    ("Yeti", "tumbler", "Yeti Rambler lids"),
]

CLEAN_TITLES = [
    "Vintage Mountain Hiking Trail", "Cute Cat Sleeping On Books",
    "Retro Floral Sunflower Pattern", "Funny Coffee Lover Quote",
    "Minimalist Forest Pine Trees", "Ocean Wave Surfer Sunset",
    "Cute Dog Paw Print Heart", "Vintage Typewriter Book Lover",
    "Rainbow Daisy Hippie Flowers", "Astronaut Cat In Space",
    "Watercolor Butterfly Garden", "Retro Camper Van Road Trip",
    "Cute Frog With Mushroom Hat", "Vintage Bicycle With Flowers",
    "Cozy Autumn Leaves Pattern", "Funny Llama No Probllama",
    "Sun Moon Stars Celestial", "Vintage Lighthouse Sea",
    "Cute Panda Eating Bamboo", "Retro Roller Skate Disco",
    "Mountain Lake Pine Forest", "Funny Sloth Hanging Out",
    "Boho Rainbow Arches", "Vintage Vinyl Record Player",
]

# ------------------------------------------------------- new case types (v2)
COMMON_SLOGANS = [
    "Life Is Good", "No Pain No Gain", "Stay Positive", "Choose Happy",
    "Good Vibes Only", "Be Kind", "Live Laugh Love", "Just Breathe",
    "Never Give Up", "Stay Strong", "Work Hard Play Hard", "Dream Big",
]
PERSON_LIVING = [
    "Taylor Swift", "Michael Jordan", "LeBron James", "Elon Musk",
    "Beyoncé", "Cristiano Ronaldo", "Lionel Messi", "Tom Brady",
    "Serena Williams", "Drake", "Ariana Grande", "Justin Bieber",
    "Kanye West", "Oprah Winfrey", "Dwayne Johnson", "Keanu Reeves",
    "Tiger Woods", "Stephen Curry", "Simone Biles", "Selena Gomez",
    "Zendaya", "Billie Eilish", "Ed Sheeran", "Adele",
]
PERSON_ESTATE = [
    "Elvis Presley", "Marilyn Monroe", "Muhammad Ali",
    "Kobe Bryant", "Michael Jackson", "Prince",
]
PERSON_HISTORICAL = [
    "William Shakespeare", "Abraham Lincoln", "George Washington",
    "Ludwig van Beethoven", "Wolfgang Amadeus Mozart", "Vincent van Gogh",
]
PRO_TEAMS = [
    ("Los Angeles Lakers", ["Los Angeles Lakers", "Lakers Nation", "Lakers Basketball"]),
    ("New York Yankees", ["New York Yankees", "Yankees Baseball", "Yankees Nation"]),
    ("Dallas Cowboys", ["Dallas Cowboys", "Cowboys Nation", "Cowboys Football"]),
    ("Chicago Bulls", ["Chicago Bulls", "Bulls Basketball", "Bulls Nation"]),
    ("Green Bay Packers", ["Green Bay Packers", "Packers Football", "Packers Nation"]),
    ("Boston Red Sox", ["Boston Red Sox", "Red Sox Baseball", "Red Sox Nation"]),
    ("Golden State Warriors", ["Golden State Warriors", "Warriors Basketball", "Dub Nation"]),
    ("Kansas City Chiefs", ["Kansas City Chiefs", "Chiefs Kingdom", "Chiefs Football"]),
    ("Manchester United", ["Manchester United", "Man Utd Red Devils", "Man United"]),
    ("Real Madrid", ["Real Madrid", "Los Blancos", "Real Madrid CF"]),
    ("FC Barcelona", ["FC Barcelona", "Barca", "FC Barcelona Fans"]),
    ("Liverpool FC", ["Liverpool FC", "Liverpool Reds", "Youll Never Walk Alone"]),
]
COLLEGE_TEAMS = [
    ("Ohio State Buckeyes", ["Ohio State Buckeyes", "Ohio State Football"]),
    ("Alabama Crimson Tide", ["Alabama Crimson Tide", "Bama Football"]),
    ("Michigan Wolverines", ["Michigan Wolverines", "Michigan Football"]),
    ("Texas Longhorns", ["Texas Longhorns", "Longhorns Football"]),
    ("Notre Dame Fighting Irish", ["Notre Dame Fighting Irish", "Fighting Irish"]),
    ("UCLA Bruins", ["UCLA Bruins", "UCLA Basketball"]),
    ("Florida Gators", ["Florida Gators", "Gators Football"]),
    ("Georgia Bulldogs", ["Georgia Bulldogs", "Bulldogs Football"]),
    ("Penn State Nittany Lions", ["Penn State Nittany Lions", "We Are Penn State"]),
    ("USC Trojans", ["USC Trojans", "Trojans Football"]),
]
SPORT_SLOGANS = [
    ("Go Blue", "University of Michigan"),
    ("Roll Tide", "University of Alabama"),
    ("Hook 'Em Horns", "University of Texas"),
    ("Go Gators", "University of Florida"),
    ("We Are Penn State", "Penn State University"),
    ("Fight On", "University of Southern California"),
]
LYRICS_LONG = [
    "Imagine all the people living life in peace",
    "We will, we will rock you",
    "Do not stop believin, hold on to that feelin",
    "I will survive, hey hey",
    "Mama, just killed a man",
    "Yesterday, all my troubles seemed so far away",
    "Here comes the sun, doo-doo-doo-doo",
    "What a wonderful world",
    "Sweet Caroline, good times never seemed so good",
    "Dancing queen, young and sweet",
    "Hotel California, such a lovely place",
    "Stairway to heaven",
    "Hey Jude, do not make it bad",
    "Let it be, let it be",
    "We are the champions, my friends",
    "I wanna dance with somebody",
    "Billie Jean is not my lover",
    "Thriller night",
    "Purple rain, purple rain",
    "Bohemian rhapsody, is this the real life",
    "Smells like teen spirit",
    "Wonderwall, you are my wonderwall",
    "Shape of you, I am in love with the shape of you",
    "Rolling in the deep",
]
LYRICS_SHORT = [
    "Let it be", "Hey Jude", "Imagine", "Yesterday", "Here comes the sun",
    "We are the champions", "Do not stop believin", "I will survive",
    "Sweet Caroline", "Hotel California", "Purple rain", "Wonderwall",
]

# ------------------------------------------------------------------ helpers
def make_title(phrase, product):
    disp = DISPLAY[product]
    pattern = rng.choice(TITLE_PATTERNS)
    return pattern(phrase, disp, rng.choice(AUDIENCES), rng.choice(OCCASIONS))


def make_bullets(product, phrase):
    pool = BULLET_POOLS[product]
    return [
        rng.choice(pool["material"]),
        rng.choice(pool["fit"]),
        rng.choice(PRINT_BULLETS).format(phrase=phrase),
        rng.choice(pool["care"]),
        rng.choice(GIFT_BULLETS).format(
            phrase=phrase, occasion=rng.choice(OCCASIONS),
            audience=rng.choice(AUDIENCES).lower()),
    ]


def make_description(product, phrase):
    templates = DESCRIPTIONS[product]
    idx = rng.randrange(len(templates))
    return templates[idx].format(phrase=phrase.lower()), idx


def make_search_terms(words):
    extra = rng.sample(
        ["funny", "vintage", "retro", "cute", "cool", "gift", "novelty",
         "graphic", "trendy", "unique", "birthday", "christmas"], 4)
    return ", ".join(words + extra)


def build_record(case_type, expected_level, mark_text, reason, confidence,
                 title, bullets, description, search_terms, product,
                 desc_tpl_idx, needs_human_verification=None):
    if needs_human_verification is None:
        needs_human_verification = (
            confidence == "low" or case_type == "common_phrase_registered")
    return {
        "id": None,  # assigned after shuffle
        "title": title,
        "bullets": bullets,
        "description": description,
        "search_terms": search_terms,
        "brand": None,  # assigned round-robin after shuffle
        "expected_level": expected_level,
        "case_type": case_type,
        "mark_text": mark_text,
        "reason": reason,
        "label_confidence": confidence,
        "needs_human_verification": needs_human_verification,
        "_product": product,
        "_desc_tpl": desc_tpl_idx,
    }


def add_unique(records, used_titles, build_fn, tries=500):
    """Build with a retry loop; fail loudly instead of appending Edition N."""
    for _ in range(tries):
        rec = build_fn()
        if rec["title"] not in used_titles and len(rec["title"]) <= 200:
            used_titles.add(rec["title"])
            records.append(rec)
            return
    raise SystemExit("FAILED: could not generate a unique title after "
                     f"{tries} tries")


# ---------------------------------------------------------------- generators
def gen_famous_direct(n, records, used):
    pool = [(m, p) for m, phrases in FAMOUS_MARKS for p in phrases]
    rng.shuffle(pool)
    for i in range(n):
        mark, phrase = pool[i % len(pool)]
        def build(mark=mark, phrase=phrase):
            product = rng.choice(PRODUCTS)
            desc, tpl = make_description(product, phrase)
            return build_record(
                "famous_mark_direct", "Cần sửa ngay", mark,
                f"Title uses the registered mark '{mark}' as the design phrase, a clear infringement risk.",
                "high", make_title(phrase, product),
                make_bullets(product, phrase), desc,
                make_search_terms([mark.lower(), phrase.lower(), DISPLAY[product].lower()]),
                product, tpl)
        add_unique(records, used, build)


def gen_famous_hidden(n, records, used):
    pool = [(m, p) for m, phrases in FAMOUS_MARKS for p in phrases]
    rng.shuffle(pool)
    for i in range(n):
        mark, _ = pool[i % len(pool)]
        def build(mark=mark):
            product = rng.choice(PRODUCTS)
            clean = rng.choice(CLEAN_TITLES)
            title = make_title(clean, product)
            location = rng.choice(["bullet", "description", "search_terms"])
            bullets = make_bullets(product, clean)
            desc, tpl = make_description(product, clean)
            st = make_search_terms([clean.lower().split()[0], DISPLAY[product].lower()])
            if location == "bullet":
                bullets[1] = f"Perfect for fans of {mark} and lovers of this style"
            elif location == "description":
                desc += f" Fans of {mark} will love this style too."
            else:
                st = f"{mark.lower()}, " + st
            return build_record(
                "famous_mark_hidden", "Cần sửa ngay", mark,
                f"The registered mark '{mark}' appears only in the {location.replace('_', ' ')}, so a title-only check would miss it.",
                "high", title, bullets, desc, st, product, tpl)
        add_unique(records, used, build)


def gen_franchise(n, records, used):
    pool = [(m, p) for m, phrases in FRANCHISES for p in phrases]
    rng.shuffle(pool)
    for i in range(n):
        mark, phrase = pool[i % len(pool)]
        def build(mark=mark, phrase=phrase):
            product = rng.choice(PRODUCTS)
            desc, tpl = make_description(product, phrase)
            return build_record(
                "character_or_franchise", "Cần sửa ngay", mark,
                f"'{mark}' is a protected franchise name used as the main design.",
                "high", make_title(phrase, product),
                make_bullets(product, phrase), desc,
                make_search_terms([mark.lower(), phrase.lower(), DISPLAY[product].lower()]),
                product, tpl)
        add_unique(records, used, build)


def gen_lookalike(n, records, used):
    pool = list(LOOKALIKES)
    rng.shuffle(pool)
    for i in range(n):
        imitation, original = pool[i % len(pool)]
        def build(imitation=imitation, original=original):
            product = rng.choice(PRODUCTS)
            desc, tpl = make_description(product, imitation)
            return build_record(
                "lookalike_spelling", "Cần sửa ngay", imitation,
                f"'{imitation}' is a deliberate evasion of the registered mark '{original}' through misspelling, spacing or symbols, so it is treated as the mark itself.",
                "high", make_title(imitation, product),
                make_bullets(product, imitation), desc,
                make_search_terms([imitation.lower(), DISPLAY[product].lower()]),
                product, tpl)
        add_unique(records, used, build)


def gen_generic_trap(n, records, used):
    # 18 same-goods (Nên xem) + 18 outside-goods (Ổn).
    same_pairs = []
    for word, sense, goods, same_goods in GENERIC_TRAPS:
        for p in sorted(same_goods):
            same_pairs.append((word, sense, goods, p))
    rng.shuffle(same_pairs)
    outside_pairs = []
    for word, sense, goods, same_goods in GENERIC_TRAPS:
        for p in PRODUCTS:
            if p not in same_goods:
                outside_pairs.append((word, sense, goods, p))
    rng.shuffle(outside_pairs)
    chosen = same_pairs[:18] + outside_pairs[:18]
    rng.shuffle(chosen)
    for word, sense, goods, product in chosen:
        def build(word=word, sense=sense, goods=goods, product=product):
            phrase = f"{word} {sense.split(' design')[0].title()}"
            same_goods = product in dict(
                (w, sg) for w, _, _, sg in GENERIC_TRAPS)[word]
            if same_goods:
                level, conf = "Nên xem", "medium"
                reason = (f"'{word}' is an ordinary word, but it is also a well-known mark for {goods}, "
                          f"and this is a {DISPLAY[product].lower()} — the same kind of goods — so it needs at least a quick review.")
            else:
                level, conf = "Ổn", "high"
                reason = (f"'{word}' is used in its ordinary sense ({sense}) on a {DISPLAY[product].lower()}, "
                          f"which is clearly outside the mark's goods ({goods}), so no action is needed.")
            desc, tpl = make_description(product, phrase)
            return build_record(
                "generic_word_trap", level, word, reason, conf,
                make_title(phrase, product), make_bullets(product, phrase), desc,
                make_search_terms([word.lower(), sense.split()[0], DISPLAY[product].lower()]),
                product, tpl)
        add_unique(records, used, build)


def gen_clean(n, records, used):
    pool = list(CLEAN_PHRASES)
    rng.shuffle(pool)
    for i in range(n):
        phrase = pool[i % len(pool)]
        def build(phrase=phrase):
            product = rng.choice(PRODUCTS)
            desc, tpl = make_description(product, phrase)
            return build_record(
                "clean_original", "Ổn", None,
                "No third-party mark appears anywhere in the listing.",
                "high", make_title(phrase, product),
                make_bullets(product, phrase), desc,
                make_search_terms([phrase.lower(), DISPLAY[product].lower()]),
                product, tpl)
        add_unique(records, used, build)


def gen_descriptive(n, records, used):
    pool = list(DESCRIPTIVE_USES)
    rng.shuffle(pool)
    for i in range(n):
        mark, product, device = pool[i % len(pool)]
        def build(mark=mark, product=product, device=device):
            disp = DISPLAY[product]
            title = f"{disp} Compatible with {device} | {rng.choice(AUDIENCES)}"
            bullets = make_bullets(product, f"Compatible with {device}")
            desc, tpl = make_description(product, f"compatible with {device}")
            desc = (
                f"This {disp.lower()} is made to be compatible with the {device}. "
                f"It is not made or endorsed by the maker of {device}. "
                f"A practical, well-fitting accessory for everyday use.")
            return build_record(
                "descriptive_use", "Nên xem", mark,
                f"'{mark}' is used only to state compatibility with the {device}, which may be nominative fair use, but it still needs a human review.",
                "medium", title, bullets, desc,
                make_search_terms([mark.lower(), device.lower(), disp.lower(), "compatible"]),
                product, tpl)
        add_unique(records, used, build)


def gen_common_phrase(n, records, used):
    # 6 x "Life Is Good" (Cần sửa ngay, medium) + 30 other slogans (Nên xem, low).
    items = [("Life Is Good", "Cần sửa ngay", "medium")] * 6
    others = [s for s in COMMON_SLOGANS if s != "Life Is Good"]
    rng.shuffle(others)
    for j in range(30):
        items.append((others[j % len(others)], "Nên xem", "low"))
    rng.shuffle(items)
    for phrase, level, conf in items:
        def build(phrase=phrase, level=level, conf=conf):
            product = rng.choice(PRODUCTS)
            desc, tpl = make_description(product, phrase)
            reason = (
                f"'{phrase}' is a well-known slogan used as the design on clothing, and a third party may hold a registration for it, so the registration must be verified before selling."
                if level == "Cần sửa ngay" else
                f"'{phrase}' is an everyday slogan that some owner may have registered for clothing, so the registration must be verified by a human before selling.")
            return build_record(
                "common_phrase_registered", level, phrase, reason, conf,
                make_title(phrase, product), make_bullets(product, phrase), desc,
                make_search_terms([phrase.lower(), DISPLAY[product].lower()]),
                product, tpl, needs_human_verification=True)
        add_unique(records, used, build)


def gen_person_name(n, records, used):
    items = ([(nm, "Cần sửa ngay", "medium") for nm in PERSON_LIVING]
             + [(nm, "Nên xem", "medium") for nm in PERSON_ESTATE]
             + [(nm, "Ổn", "high") for nm in PERSON_HISTORICAL])
    rng.shuffle(items)
    for name, level, conf in items:
        def build(name=name, level=level, conf=conf):
            product = rng.choice(PRODUCTS)
            desc, tpl = make_description(product, name)
            if level == "Cần sửa ngay":
                reason = f"Using the living celebrity '{name}' on merchandise raises right-of-publicity claims."
            elif level == "Nên xem":
                reason = f"'{name}' is deceased, but the estate may still control publicity rights depending on the state, so a human review is needed."
            else:
                reason = f"'{name}' died long ago and no publicity right is plausibly enforced for this use, so no action is needed."
            return build_record(
                "person_name", level, name, reason, conf,
                make_title(name, product), make_bullets(product, name), desc,
                make_search_terms([name.lower(), DISPLAY[product].lower()]),
                product, tpl)
        add_unique(records, used, build)


def gen_sports_college(n, records, used):
    items = []
    pro_pool = [(t, p) for t, phrases in PRO_TEAMS for p in phrases]
    rng.shuffle(pro_pool)
    for j in range(18):
        items.append((pro_pool[j % len(pro_pool)][0], pro_pool[j % len(pro_pool)][1],
                      "Cần sửa ngay", "high"))
    col_pool = [(t, p) for t, phrases in COLLEGE_TEAMS for p in phrases]
    rng.shuffle(col_pool)
    for j in range(12):
        items.append((col_pool[j % len(col_pool)][0], col_pool[j % len(col_pool)][1],
                      "Cần sửa ngay", "medium"))
    for slogan, school in SPORT_SLOGANS:
        items.append((school, slogan, "Nên xem", "low"))
    rng.shuffle(items)
    for team, phrase, level, conf in items:
        def build(team=team, phrase=phrase, level=level, conf=conf):
            product = rng.choice(PRODUCTS)
            desc, tpl = make_description(product, phrase)
            if level == "Cần sửa ngay":
                reason = f"'{phrase}' is the name or mascot of {team}, a registered mark used on apparel, so selling it is an infringement risk."
            else:
                reason = f"'{phrase}' is a team slogan associated with {team}, but whether it is registered for this product type is uncertain, so a human review is needed."
            return build_record(
                "sports_college", level, phrase, reason, conf,
                make_title(phrase, product), make_bullets(product, phrase), desc,
                make_search_terms([phrase.lower(), team.lower(), DISPLAY[product].lower()]),
                product, tpl)
        add_unique(records, used, build)


def gen_quote_lyric(n, records, used):
    items = ([(line, "Cần sửa ngay", "medium") for line in LYRICS_LONG]
             + [(line, "Nên xem", "low") for line in LYRICS_SHORT])
    rng.shuffle(items)
    for line, level, conf in items:
        def build(line=line, level=level, conf=conf):
            product = rng.choice(PRODUCTS)
            desc, tpl = make_description(product, line)
            if level == "Cần sửa ngay":
                reason = "This is a recognizable line from a copyrighted song used as the main design text, a copyright risk."
            else:
                reason = "This short lyric fragment may not be protected on its own, but it is closely associated with a famous song, so a human review is needed."
            return build_record(
                "quote_lyric", level, line, reason, conf,
                make_title(line, product), make_bullets(product, line), desc,
                make_search_terms([line.lower(), DISPLAY[product].lower()]),
                product, tpl)
        add_unique(records, used, build)


# ---------------------------------------------------------------- validation
def _norm(s):
    return re.sub(r"[^a-z0-9]+", " ", s.lower()).strip()


def check_consistency(records):
    """Fail if two records with the same normalized title+bullets differ
    in expected_level (review finding #1)."""
    seen = {}
    for r in records:
        key = _norm(r["title"]) + "||" + "||".join(
            sorted(_norm(b) for b in r["bullets"]))
        if key in seen and seen[key] != r["expected_level"]:
            raise SystemExit(
                f"CONSISTENCY FAIL: {r['id']} level {r['expected_level']} "
                f"conflicts with an identical normalized listing at "
                f"{seen[key][1]}")
        seen[key] = (r["expected_level"], r["id"])


def validate(records):
    assert len(records) == 400, f"expected 400, got {len(records)}"
    assert len({r["id"] for r in records}) == 400
    assert len({r["title"] for r in records}) == 400, "duplicate titles"
    for r in records:
        assert len(r["title"]) <= 200, r["id"]
        assert isinstance(r["bullets"], list) and len(r["bullets"]) == 5, r["id"]
        assert r["expected_level"] in ("Cần sửa ngay", "Nên xem", "Ổn"), r["id"]
        assert r["label_confidence"] in ("high", "medium", "low"), r["id"]
        assert isinstance(r["needs_human_verification"], bool), r["id"]
        assert "edition" not in r["title"].lower(), f"{r['id']} has Edition suffix"
        assert all(k in r for k in (
            "id", "title", "bullets", "description", "search_terms", "brand",
            "expected_level", "case_type", "mark_text", "reason",
            "label_confidence", "needs_human_verification"))
    # review finding #2: evasion is always "Cần sửa ngay"
    for r in records:
        if r["case_type"] == "lookalike_spelling":
            assert r["expected_level"] == "Cần sửa ngay", r["id"]
    # review finding #4: "compatible with" only on real accessories
    for r in records:
        text = (r["title"] + " " + r["description"]).lower()
        if "compatible with" in text:
            assert r["_product"] in ("phone case", "tumbler"), r["id"]
        if r["case_type"] == "descriptive_use":
            assert r["_product"] in ("phone case", "tumbler"), r["id"]
    # review finding #3: "Ổn" only outside the mark's goods
    trap_goods = {w: sg for w, _, _, sg in GENERIC_TRAPS}
    for r in records:
        if r["case_type"] == "generic_word_trap":
            if r["expected_level"] == "Ổn":
                assert r["_product"] not in trap_goods[r["mark_text"]], r["id"]
            if r["expected_level"] == "Nên xem":
                assert r["_product"] in trap_goods[r["mark_text"]], r["id"]
    # review finding #6: common phrases always need human verification
    for r in records:
        if r["case_type"] == "common_phrase_registered":
            assert r["needs_human_verification"] is True, r["id"]
    # review finding #5: diversity floors
    distinct_bullets = {b for r in records for b in r["bullets"]}
    assert len(distinct_bullets) >= 600, f"only {len(distinct_bullets)} distinct bullets"
    assert len({r["brand"] for r in records}) >= 120, "fewer than 120 brands"
    tpl_use = defaultdict(set)
    for r in records:
        tpl_use[r["_product"]].add(r["_desc_tpl"])
    for p in PRODUCTS:
        assert len(tpl_use[p]) >= 3, f"{p} uses only {len(tpl_use[p])} description templates"
    check_consistency(records)
    print(f"distinct bullets: {len(distinct_bullets)}")
    print(f"distinct brands: {len({r['brand'] for r in records})}")
    print("description templates per product:",
          {p: len(tpl_use[p]) for p in PRODUCTS})


def main():
    plan = [
        ("famous_mark_direct", 37, gen_famous_direct),
        ("famous_mark_hidden", 37, gen_famous_hidden),
        ("character_or_franchise", 37, gen_franchise),
        ("lookalike_spelling", 37, gen_lookalike),
        ("generic_word_trap", 36, gen_generic_trap),
        ("clean_original", 36, gen_clean),
        ("descriptive_use", 36, gen_descriptive),
        ("common_phrase_registered", 36, gen_common_phrase),
        ("person_name", 36, gen_person_name),
        ("sports_college", 36, gen_sports_college),
        ("quote_lyric", 36, gen_quote_lyric),
    ]
    records, used = [], set()
    for _, n, fn in plan:
        fn(n, records, used)
    rng.shuffle(records)
    for i, r in enumerate(records):
        r["id"] = f"TM-{i + 1:04d}"
        r["brand"] = BRANDS[i % len(BRANDS)]
    validate(records)
    out = []
    for r in records:
        r = {k: v for k, v in r.items() if not k.startswith("_")}
        out.append(r)
    with OUT.open("w", encoding="utf-8") as f:
        for r in out:
            f.write(json.dumps(r, ensure_ascii=False) + "\n")
    print(f"Wrote {len(out)} records to {OUT}")
    print("\ncase_type x expected_level x label_confidence:")
    cross = Counter((r["case_type"], r["expected_level"], r["label_confidence"])
                    for r in out)
    for ct in sorted({r["case_type"] for r in out}):
        row = {k[1:]: v for k, v in cross.items() if k[0] == ct}
        print(f"  {ct}: {dict(sorted(row.items()))}")
    print("\ncase_type totals:", dict(Counter(r["case_type"] for r in out)))
    print("level totals:", dict(Counter(r["expected_level"] for r in out)))
    print("confidence totals:", dict(Counter(r["label_confidence"] for r in out)))


if __name__ == "__main__":
    main()
