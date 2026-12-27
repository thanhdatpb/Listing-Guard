#!/usr/bin/env python3
"""Writes adr144-clean.v1.jsonl (ADR-144): 200 made-up clean listings of real length, four product kinds, Etsy and Amazon shape.

Every phrase was written for Listing Guard from general knowledge of print-on-demand listings. No real listing, design or mark list was read.
It was written before any rule or list of ADR-144 changed. The output is deterministic: python3 -I generate-adr144-clean.py
"""
import json
import random
from pathlib import Path

KINDS = {
    "shirt": {
        "words": ["Shirt", "Tee", "T-Shirt", "Top"],
        "amazon": "SHIRT",
        "etsy": "T-shirts",
        "fabric": [
            "Soft ring spun cotton that feels good all day.",
            "Lightweight cotton blend with a relaxed unisex fit.",
            "Made of airlume combed cotton, smooth and breathable.",
            "Midweight 100% cotton that keeps its shape after washing.",
            "Heather colors are a cotton and polyester blend.",
        ],
        "care": [
            "Machine wash cold, inside out, with like colors.",
            "Wash inside out in cold water and tumble dry low.",
            "Turn inside out before washing and do not iron the print.",
            "Tumble dry on low heat or hang to dry.",
            "Do not bleach or dry clean.",
        ],
        "size": [
            "Unisex sizes from small to 3XL, check the size chart before ordering.",
            "True to size; size up for an oversized look.",
            "Adult sizes run true to size, youth sizes are listed separately.",
        ],
        "blank": [
            "Printed on the Gildan 5000 unisex shirt.",
            "Printed on the Bella Canvas 3001 unisex tee.",
            "Printed on a Comfort Colors 1717 garment dyed shirt.",
            "Printed on the Next Level 3600 unisex tee.",
            "Printed on a Hanes 5250 cotton tee.",
        ],
    },
    "sweatshirt": {
        "words": ["Sweatshirt", "Crewneck", "Pullover", "Sweater"],
        "amazon": "SWEATSHIRT",
        "etsy": "Sweatshirts",
        "fabric": [
            "Cozy fleece lining with a soft cotton blend outside.",
            "Medium heavy blend that is warm without feeling bulky.",
            "Ribbed cuffs and waistband keep the fit neat.",
            "Brushed interior for a warm and soft feel.",
        ],
        "care": [
            "Machine wash cold inside out and tumble dry on low heat.",
            "Wash with like colors, inside out, to protect the print.",
            "Hang dry if you want the colors to stay bright longer.",
        ],
        "size": [
            "Unisex fit from small to 5XL, see the size chart in the photos.",
            "Order your usual size for a relaxed fit.",
            "Size up if you like a roomy, slouchy look.",
        ],
        "blank": [
            "Printed on the Gildan 18000 crewneck sweatshirt.",
            "Made with the Comfort Colors 1566 pullover sweatshirt.",
            "Printed on a Jerzees 562 NuBlend crewneck.",
            "Printed on the Independent Trading SS3000 sweatshirt.",
            "Printed on a Champion S600 crewneck sweatshirt.",
        ],
    },
    "mug": {
        "words": ["Mug", "Coffee Mug", "Cup", "Tea Cup"],
        "amazon": "MUG",
        "etsy": "Mugs",
        "fabric": [
            "Glossy white ceramic with a comfortable handle.",
            "Sturdy stoneware that holds 11 or 15 ounces.",
            "The design is printed on both sides so left handed friends see it too.",
        ],
        "care": [
            "Dishwasher and microwave safe.",
            "Hand washing keeps the print looking new for longer.",
            "Safe for the microwave and the top rack of the dishwasher.",
        ],
        "size": [
            "Choose between the 11 oz and the 15 oz size.",
            "The 15 oz mug is perfect for a big morning refill.",
        ],
        "blank": [
            "Printed on an ORCA 11 oz white ceramic mug blank.",
            "Made with a Duraglaze 11 oz sublimation mug.",
            "Printed on a Sublimation Depot 15 oz ceramic mug.",
        ],
    },
    "tote": {
        "words": ["Tote Bag", "Tote", "Canvas Bag", "Shopping Bag"],
        "amazon": "TOTE_BAG",
        "etsy": "Tote Bags",
        "fabric": [
            "Heavy natural canvas with reinforced handles.",
            "Roomy cotton canvas that carries books, snacks and more.",
            "Sturdy bottom gusset so it stands up on the counter.",
        ],
        "care": [
            "Spot clean or machine wash cold and air dry.",
            "Wash cold inside out and lay flat to dry.",
            "Iron on the reverse side only.",
        ],
        "size": [
            "About 15 by 16 inches with a long shoulder strap.",
            "Large enough for a laptop, a lunch and a water bottle.",
        ],
        "blank": [
            "Printed on the Liberty Bags 8502 canvas tote.",
            "Printed on a BAGedge 12 oz canvas tote bag.",
            "Made with the Q-Tees Q800 cotton tote.",
        ],
    },
}

# niche, design phrase, the people, a second phrase, search terms of the niche
NICHES = [
    ("Coffee", "But First Coffee", "Coffee Lovers", "Caffeine Addict", ["coffee lover", "caffeine lover", "morning person", "coffee time"]),
    ("Teacher", "Teaching Is My Superpower", "Teachers", "Back to School", ["teacher gift", "teacher appreciation", "first day of school", "classroom"]),
    ("Nurse", "Night Shift Crew", "Nurses", "Nurse Week", ["nurse gift", "nursing student", "rn life", "night shift"]),
    ("Dog Mom", "Rescue Dog Mom", "Dog Lovers", "Fur Mama", ["dog mom", "dog lover", "puppy parent", "pet gift"]),
    ("Cat", "Home Is Where the Cat Is", "Cat Lovers", "Crazy Cat Lady", ["cat mom", "cat lover", "kitten gift", "meow"]),
    ("Fishing", "Reel Cool Dad", "Fishermen", "Lake Life", ["fishing gift", "fisherman", "lake life", "dad gift"]),
    ("Camping", "Happy Campers", "Campers", "Outdoor Adventure", ["camping gift", "camp trip", "nature lover", "campfire"]),
    ("Gardening", "Plant More Flowers", "Gardeners", "Plant Lady", ["garden gift", "plant lover", "green thumb", "flower lover"]),
    ("Reading", "Just One More Chapter", "Book Lovers", "Book Club", ["book lover", "reading gift", "bookworm", "library"]),
    ("Baking", "Life Is What You Bake It", "Home Bakers", "Kitchen Queen", ["baker gift", "baking lover", "cookie maker", "kitchen"]),
    ("Yoga", "Stay Calm and Breathe", "Yoga Lovers", "Good Vibes", ["yoga gift", "meditation", "self care", "namaste"]),
    ("Hiking", "The Mountains Are Calling", "Hikers", "Trail Days", ["hiking gift", "mountain lover", "trail life", "explore more"]),
    ("Softball", "Softball Mama", "Softball Families", "Game Day", ["softball mom", "game day", "team mom", "sports mom"]),
    ("Soccer", "Loud Proud Soccer Mom", "Soccer Parents", "Weekend Games", ["soccer mom", "sideline", "soccer family", "game day"]),
    ("Grandma", "Blessed Grandma", "Grandmothers", "Nana Life", ["grandma gift", "nana gift", "grandmother", "new grandma"]),
    ("New Dad", "Dad Est This Year", "New Fathers", "Fatherhood", ["new dad gift", "first time dad", "daddy", "fathers day"]),
    ("Birthday", "Birthday Squad", "Birthday Girls", "Party Time", ["birthday girl", "birthday party", "birthday gift", "party favor"]),
    ("Bride Tribe", "Bride Squad", "Brides and Bridesmaids", "Bachelorette Party", ["bachelorette", "bridal party", "bridesmaid gift", "wedding weekend"]),
    ("Family Reunion", "Our Roots Run Deep", "Big Families", "Summer Gathering", ["family reunion", "matching family", "family trip", "relatives"]),
    ("Cruise", "Cruise Mode On", "Cruise Travelers", "Vacation Crew", ["cruise squad", "vacation", "family cruise", "ocean trip"]),
    ("Beach Trip", "Salty Hair Sandy Toes", "Beach Lovers", "Summer Vibes", ["beach vacation", "summer trip", "at the beach", "girls trip"]),
    ("Christmas", "Merry and Bright", "Holiday Lovers", "Cozy Season", ["christmas gift", "stocking stuffer", "holiday party", "winter"]),
    ("Halloween", "Spooky Season", "Ghost Lovers", "Trick or Treat", ["halloween party", "spooky", "witchy", "pumpkin patch"]),
    ("Fall", "Pumpkin Spice Everything", "Autumn Lovers", "Sweater Weather", ["fall vibes", "autumn", "pumpkin spice", "harvest"]),
    ("Spring", "Bloom Where You Are Planted", "Spring Lovers", "Wildflower Days", ["spring outfit", "floral", "easter gift", "blossom"]),
    ("Fourth of July", "Red White and Blue Crew", "Patriots", "Summer Cookout", ["fourth of july", "patriotic", "red white blue", "cookout"]),
    ("Thanksgiving", "Thankful and Blessed", "Big Eaters", "Turkey Trot", ["thanksgiving", "thankful", "friendsgiving", "fall dinner"]),
    ("Valentine", "Love You More", "Sweethearts", "Date Night", ["valentines gift", "galentines", "love gift", "anniversary"]),
    ("Graduation", "The Best Is Yet to Come", "Graduates", "Senior Year", ["graduation gift", "class of", "senior gift", "college bound"]),
    ("Retirement", "Retired and Loving It", "Retirees", "No More Alarms", ["retirement gift", "retiree", "happy retirement", "coworker gift"]),
    ("Horse", "Hold Your Horses", "Horse Lovers", "Barn Days", ["horse lover", "equestrian", "barn life", "cowgirl"]),
    ("Farm", "Farm Fresh Living", "Farmers", "Country Roads", ["farm life", "farmer gift", "country girl", "barnyard"]),
    ("Chicken", "Chicken Whisperer", "Chicken Keepers", "Egg Dealer", ["chicken mom", "backyard chickens", "farm gift", "hen"]),
    ("Bee", "Bee Kind Always", "Beekeepers", "Save the Bees", ["bee lover", "kindness", "beekeeper gift", "honey"]),
    ("Sunflower", "Be the Sunshine", "Sunflower Fans", "Golden Hour", ["sunflower gift", "boho", "positive quote", "sunshine"]),
    ("Lake", "Lake Days Best Days", "Lake Families", "Boat Life", ["lake trip", "boating gift", "summer at the lake", "dock days"]),
    ("Wine", "Sip Happens", "Wine Lovers", "Girls Night", ["wine lover", "girls night", "wine gift", "brunch"]),
    ("Taco", "Taco Bout a Party", "Taco Fans", "Cinco de Mayo", ["taco lover", "cinco de mayo", "fiesta", "foodie gift"]),
    ("Pickle", "Big Dill Energy", "Pickle Lovers", "Snack Time", ["pickle lover", "funny food", "foodie", "gag gift"]),
    ("Crafting", "Crafting Is My Therapy", "Crafters", "Weekend Projects", ["crafter gift", "diy lover", "sewing", "maker"]),
    ("Crochet", "One More Row", "Crochet Lovers", "Yarn Stash", ["crochet gift", "yarn lover", "knitting", "handmade"]),
    ("Music", "Play It Loud", "Music Lovers", "Vinyl Nights", ["music lover", "musician gift", "vintage record", "retro"]),
    ("Art", "Make Art Every Day", "Artists", "Paint Night", ["artist gift", "art teacher", "painter", "creative"]),
    ("Librarian", "Quiet Please Magic Happens", "Librarians", "Story Time", ["librarian gift", "library week", "read more", "book nerd"]),
    ("Bus Driver", "Best Bus Driver Ever", "Bus Drivers", "School Route", ["bus driver gift", "school staff", "appreciation", "thank you gift"]),
    ("First Responder", "Proud to Serve", "First Responders", "Station Life", ["first responder", "firefighter wife", "dispatcher gift", "hero"]),
    ("Sibling", "Big Brother Again", "Big Brothers", "Baby Announcement", ["big brother", "big sister", "pregnancy reveal", "sibling gift"]),
    ("Best Friend", "Partners in Crime", "Best Friends", "Long Distance", ["best friend gift", "bestie", "matching", "friendship"]),
    ("Y2K", "Butterfly Era", "Trend Lovers", "Throwback Style", ["y2k", "aesthetic", "trendy", "throwback"]),
    ("Pickleball", "Dink Responsibly", "Pickleball Players", "Court Days", ["pickleball", "paddle sport", "court life", "retiree gift"]),
]

SEPARATORS = [", ", ", ", ", ", " | ", " - "]
ADJECTIVES = ["Funny", "Cute", "Retro", "Vintage Style", "Trendy", "Boho", "Minimalist", "Colorful"]
USES = [
    "Wear it to the office, to brunch or on a lazy day at home.",
    "Perfect for family and friends who love {niche_lower} as much as you do.",
    "Great for matching with your group on a road trip.",
    "A thoughtful present for birthdays, holidays and just because.",
    "Makes a sweet stocking stuffer for {people_lower}.",
    "Bring it along to work, to school or to the game.",
    "Order one for yourself and one for your best friend.",
    "Easy to dress up with a jacket or keep casual with jeans.",
    "A fun pick for a party, a reunion or a weekend away.",
    "It looks great at the beach, at home or around town.",
    "Show your {niche_lower} pride everywhere you go.",
    "Friends will ask where you got it.",
]
INTRO = [
    "Say hello to your new favorite {thing}.",
    "This {thing} was made for {people_lower} who like to smile.",
    "Our {design} design brings a little joy to every day.",
    "Celebrate {niche_lower} with this cheerful {thing}.",
]
DESIGN = [
    "The {design} artwork is drawn in our studio and printed with care.",
    "Bold lettering and warm colors make the message easy to read.",
    "The design sits nicely in the center and looks great from across the room.",
    "We kept the style simple so it goes with almost anything.",
]
BODY = [
    "Each item is made to order, which helps us waste less.",
    "We use water based inks that stay soft after many washes.",
    "Colors may look a little different on your screen than in real life.",
    "Please check the size chart in the listing photos before you order.",
    "Production takes two to five business days.",
    "Custom names and colors are welcome, just send us a message.",
    "For custom orders a digital proof is sent within 24 hours.",
    "If anything arrives damaged, message us and we will make it right.",
    "Gift notes can be added at checkout.",
    "We pack every order by hand in our small shop.",
    "It is a lovely gift for someone who has everything.",
    "You can wear it all year long.",
    "Thank you for supporting a small business.",
]
SHOP = [
    "Orders ship with USPS and you get a tracking number by email.",
    "Pay safely with PayPal, Visa or Mastercard at checkout.",
    "Follow our shop on Instagram for new designs every week.",
    "Tag us on Facebook or TikTok so we can share your photo.",
    "Rush shipping with FedEx or UPS is available on request.",
    "Visit our Etsy shop for more matching items.",
]
GENERIC_TERMS = [
    "gift for her", "gift for him", "gift for mom", "birthday present", "funny gift", "unisex gift", "custom gift", "coworker gift",
    "holiday gift", "cute gift idea", "graphic print", "retro style", "friend gift", "small business", "matching set",
]


def fill(sentence, context):
    return sentence.format(**context)


def listing(index, niche, kind_name, etsy, rng):
    name, design, people, second, terms = niche
    kind = KINDS[kind_name]
    words = rng.sample(kind["words"], 3)
    context = {"niche_lower": name.lower(), "people_lower": people.lower(), "design": design, "thing": words[0].lower()}
    phrases = [f"{design} {words[0]}", f"{rng.choice(ADJECTIVES)} {name} {words[1]}", second, f"Gift for {people}"]
    title = rng.choice(SEPARATORS).join(phrases)
    fabric, care, size = rng.choice(kind["fabric"]), rng.choice(kind["care"]), rng.choice(kind["size"])
    uses = [fill(use, context) for use in rng.sample(USES, 2)]
    shop = rng.sample(SHOP, 1) if rng.random() < 0.25 else []
    body = rng.sample(BODY, 4 - len(shop))
    description = " ".join([fill(rng.choice(INTRO), context), fill(rng.choice(DESIGN), context), fabric, care, size,
                            fill(rng.choice(USES), context)] + body + shop + ["Happy shopping!"])
    search = rng.sample(terms, len(terms)) + [f"{name.lower()} {words[0].lower()}", f"funny {name.lower()} {words[1].lower()}"]
    search += rng.sample(GENERIC_TERMS, 13 - len(search))
    record = {"id": f"A144-{index:03d}", "kind": kind_name, "title": title, "description": description, "expected_level": "Ổn",
              "blank": rng.choice(kind["blank"])}
    if etsy:
        record.update(marketplace="ETSY", category=kind["etsy"], tags=search)
    else:
        record.update(marketplace="AMAZON", product_type=kind["amazon"], bullets=[fabric, care, size] + uses, search_terms=", ".join(search))
    return record


def main():
    rng = random.Random(144)
    records = []
    kinds = list(KINDS)
    for index in range(200):
        niche = NICHES[index % len(NICHES)]
        # each niche meets every kind once over the four rounds; the shape alternates so that each kind has both shapes
        kind_name = kinds[(index + index // len(NICHES)) % len(kinds)]
        records.append(listing(index + 1, niche, kind_name, (index // 4) % 2 == 0, rng))
    target = Path(__file__).with_name("adr144-clean.v1.jsonl")
    target.write_text("".join(json.dumps(record, ensure_ascii=False, sort_keys=True) + "\n" for record in records), encoding="utf-8", newline="\n")
    print(f"{len(records)} listings written to {target.name}")


if __name__ == "__main__":
    main()
