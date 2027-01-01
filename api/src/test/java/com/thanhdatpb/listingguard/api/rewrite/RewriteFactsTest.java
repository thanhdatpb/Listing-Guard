package com.thanhdatpb.listingguard.api.rewrite;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** What a rewrite may not do to the facts of a listing, on made-up listings. */
class RewriteFactsTest {

    private static ObjectNode listing(String title, String description) {
        ObjectNode listing = JsonNodeFactory.instance.objectNode();
        listing.put("title", title);
        listing.put("description", description);
        listing.put("price", "19.99");
        listing.put("who_made", "i_did");
        listing.put("when_made", "made_to_order");
        return listing;
    }

    private static final RewriteFacts.Facts FACTS = RewriteFacts.facts(listing("Ceramic mugs 11oz",
            "Not dishwasher safe. The bag has a waterproof lining. Lead free glaze."));

    private static String problem(String proposed, String current) {
        return RewriteFacts.problem(proposed, current, FACTS);
    }

    /** A proposal for the title of a listing that says nothing else. */
    private static String retitled(String current, String proposed) {
        return RewriteFacts.problem(proposed, current, RewriteFacts.facts(listing(current, "")));
    }

    @Test
    void aNumberOrAClaimTheListingDoesNotStateIsRefused() {
        assertThat(problem("Ceramic mug 11 oz", "Ceramic mugs 11oz")).isNull();
        assertThat(problem("Plain mug", "Ceramic mugs 11oz")).isNull();
        assertThat(problem("Ceramic mug 12 oz", "Ceramic mugs 11oz")).contains("number");
        assertThat(problem("Stoneware mug", "Ceramic mugs 11oz")).contains("claim");
        assertThat(problem("Organic ceramic mug", "Ceramic mugs 11oz")).contains("claim");
        // the price is not a fact of the text, and a code such as made_to_order states nothing
        assertThat(problem("Ceramic mug 19.99", "Ceramic mugs 11oz")).contains("number");
        assertThat(problem("Handmade ceramic mug", "Ceramic mugs 11oz")).contains("claim");
        // a possessive or a plural is the same claim, and performance words are claims too
        assertThat(retitled("Soft blanket", "Baby's soft blanket")).contains("claim");
        assertThat(retitled("Soft blanket", "Kid's soft blanket")).contains("claim");
        assertThat(retitled("Soft blanket", "Soft blanket for babies")).contains("claim");
        assertThat(retitled("Soft blanket", "Machine washable soft blanket")).contains("claim");
    }

    /** A model may not add a claim about rights or law: only the seller can know it, and no check here proves it (AI-QA03). */
    @Test
    void aClaimAboutRightsOrLawTheListingDoesNotStateIsRefused() {
        assertThat(problem("Trademark ceramic mug", "Ceramic mugs 11oz")).contains("claim");
        assertThat(problem("Copyright cleared ceramic mug", "Ceramic mugs 11oz")).contains("claim");
        assertThat(problem("Patented ceramic mug", "Ceramic mugs 11oz")).contains("claim");
        assertThat(problem("Legal ceramic mug", "Ceramic mugs 11oz")).contains("claim");
        assertThat(problem("Registered design ceramic mug", "Ceramic mugs 11oz")).contains("claim");
        // what the listing states itself may stay
        assertThat(retitled("Registered nurse mug", "Mug for a registered nurse")).isNull();
    }

    @Test
    void aNegatedWordDoesNotStateItselfAndANegationIsNotDropped() {
        assertThat(problem("Dishwasher safe mug", "Ceramic mugs 11oz")).contains("claim");
        assertThat(problem("Waterproof bag", "Not waterproof bag")).contains("negation");
        assertThat(problem("Lead glaze", "Lead free glaze")).contains("negation");
        assertThat(problem("Not waterproof bag", "Not waterproof bag for tea")).isNull();
        // a boast is not a promise: it may go
        assertThat(problem("Ceramic mug", "No. 11 ceramic mug free shipping")).isNull();
    }

    @Test
    void aContractionAndADenialFurtherAlongAreRead() {
        assertThat(retitled("This mug isn't dishwasher safe", "Dishwasher safe mug")).isNotNull();
        assertThat(retitled("Mug not safe for dishwasher", "Dishwasher mug")).contains("negation");
        assertThat(retitled("Not machine washable tee", "Washable tee")).contains("negation");
        assertThat(retitled("Not a toy", "A toy for the shelf")).contains("negation");
        // a denial may not be added to what the listing states either
        assertThat(retitled("Dishwasher safe mug", "Not dishwasher safe mug")).contains("claim");
    }

    @Test
    void theListingsOwnNegatedWordsMayStay() {
        assertThat(retitled("Non-slip wooden tray", "Wooden tray, non-slip")).isNull();
        assertThat(retitled("Non-toxic ceramic mug", "Ceramic mug non-toxic")).isNull();
        assertThat(retitled("Mug, not dishwasher safe", "Not dishwasher safe mug")).isNull();
        assertThat(retitled("No. 1 Ceramic Mug", "Ceramic Mug")).isNull();
    }

    @Test
    void anXFreePromiseIsAClaimOfItsOwn() {
        assertThat(retitled("Cookie mix free shipping", "Gluten free cookie mix")).contains("claim");
        assertThat(retitled("Soy candle free shipping", "Alcohol free candle")).contains("claim");
        assertThat(RewriteFacts.problem("Cadmium free glaze", "Glaze", RewriteFacts.facts(listing("Glaze", "Lead free glaze."))))
                .contains("claim");
        // "free of" and "free from" deny what follows; "lead free shipping" says nothing of lead
        assertThat(retitled("Glaze free of lead", "Lead ceramic glaze")).contains("negation");
        assertThat(retitled("Ceramic glaze free shipping", "Glaze free of lead")).contains("claim");
        assertThat(retitled("Essential oil free shipping", "Essential oil")).isNull();
        assertThat(retitled("No gluten flour", "Gluten free flour")).isNull();
    }

    @Test
    void aDenialIsReadAcrossPunctuationAndLists() {
        RewriteFacts.Facts facts = RewriteFacts.facts(listing("Ceramic travel mug",
                "Dishwasher safe: no. Waterproof? No. Do not put in oven, microwave, or freezer."));
        assertThat(RewriteFacts.problem("Dishwasher safe mug", "Ceramic travel mug", facts)).contains("claim");
        assertThat(RewriteFacts.problem("Waterproof mug", "Ceramic travel mug", facts)).contains("claim");
        assertThat(RewriteFacts.problem("Microwave travel mug", "Ceramic travel mug", facts)).contains("claim");
        assertThat(retitled("This mug isnt dishwasher safe", "Dishwasher safe mug")).isNotNull();
        assertThat(retitled("Vinyl sticker not for outdoor use", "Outdoor use vinyl sticker")).contains("negation");
    }

    @Test
    void aProductNamedWithNoMayBeReordered() {
        assertThat(retitled("No Show Socks Cotton 6 Pack", "Cotton No Show Socks 6 Pack")).isNull();
        assertThat(retitled("No Pull Dog Harness Large", "Large No Pull Dog Harness")).isNull();
        assertThat(retitled("Never Give Up Wooden Sign", "Wooden Sign Never Give Up")).isNull();
        assertThat(retitled("No Show Socks", "Show Socks")).contains("negation");
    }

    @Test
    void numbersStemsAndMarkupAreRead() {
        assertThat(retitled("Mug 11 oz", "Mug ½ oz")).contains("number");
        assertThat(RewriteFacts.problem("100 cotton tee gift", "Soft cotton tee gift",
                RewriteFacts.facts(listing("Soft cotton tee gift", "<p style=\"margin:100px\">Soft tee</p>")))).contains("number");
        assertThat(retitled("Ruler 10 inches long", "Ruler 10 inch")).isNull();
        assertThat(retitled("Gold tone ring gift", "Titanium ring gift")).contains("claim");
        // "no 925 silver" denies it; only "No 1" is a boast
        assertThat(RewriteFacts.problem("925 silver ring", "Silver tone ring",
                RewriteFacts.facts(listing("Silver tone ring", "This is no 925 silver.")))).contains("number");
    }

    /** A proposal for the title of a listing with a description. */
    private static String about(String title, String description, String proposed) {
        return RewriteFacts.problem(proposed, title, RewriteFacts.facts(listing(title, description)));
    }

    @Test
    void anXFreePromiseDeniesAMaterialToo() {
        assertThat(retitled("Leather-free wallet for men gift", "Leather wallet for men")).isNotNull();
        assertThat(about("Vegan bag gift for her", "Our bags are 100% leather free.", "Leather bag for her")).contains("claim");
        assertThat(about("Winter throw blanket gift", "Soft and fur free.", "Fur throw blanket gift")).contains("claim");
        assertThat(about("Warm winter socks gift", "Wool free, itch free.", "Warm wool socks gift")).contains("claim");
        // every item of a list before "free" is absent
        assertThat(about("Glaze set", "Lead and cadmium free.", "Lead glaze set")).contains("claim");
        assertThat(about("Glaze set", "Lead & cadmium free.", "Lead glaze set")).contains("claim");
        assertThat(about("Body wash", "Paraben, sulfate and phthalate free.", "Paraben body wash")).contains("claim");
    }

    @Test
    void aQualifiedMaterialKeepsItsQualifier() {
        assertThat(retitled("Zorvexquill faux leather wallet", "Leather wallet gift")).contains("claim");
        assertThat(retitled("Gold plated ring for her gift", "Solid gold ring for her")).contains("claim");
        assertThat(retitled("Gold tone necklace gift for her", "Gold necklace gift for her")).contains("claim");
        assertThat(retitled("Silver plated spoon set gift", "Silver spoon set gift")).contains("claim");
        assertThat(retitled("Vegan leather bag gift for her", "Leather bag gift for her")).contains("claim");
        assertThat(retitled("Imitation pearl earrings gift set", "Pearl earrings gift set")).contains("claim");
        assertThat(retitled("Faux fur blanket gift idea", "Fur blanket gift idea")).contains("claim");
        assertThat(retitled("Wood effect wall clock gift", "Wood wall clock gift")).contains("claim");
        assertThat(about("Lab grown diamond ring gift", "Natural beauty.", "Natural diamond ring gift")).contains("claim");
        // another mention of leather in the listing does not lift what the title says
        assertThat(about("Faux leather wallet", "Leather care tips included.", "Leather wallet")).contains("claim");
        assertThat(retitled("Gold plated ring gift", "Gift ring, gold plated")).isNull();
        assertThat(retitled("Faux leather wallet", "Wallet in faux leather")).isNull();
        assertThat(retitled("Man made leather belt", "Belt in man made leather")).isNull();
    }

    @Test
    void anInlineTagDoesNotBreakANegationAndALineTagEndsALine() {
        for (String description : new String[] {"This mug is <b>not</b> dishwasher safe.", "This mug is <em>not</em> dishwasher safe.",
                "This mug is <span class=\"x\">not</span> dishwasher safe.", "This mug is not<br>dishwasher safe."}) {
            assertThat(about("Zorvexquill ceramic mug", "Food safe glaze. " + description, "Dishwasher safe mug"))
                    .as(description).contains("claim");
        }
        assertThat(about("Ceramic mug", "Our glaze is <b>lead</b> free.", "Lead glaze gift set")).contains("claim");
        assertThat(about("Ceramic mug", "<ul><li>Not a toy</li><li>Dishwasher safe</li></ul>", "Dishwasher safe mug")).isNull();
    }

    @Test
    void commonNegationWordingIsRead() {
        assertThat(about("Soft toy", "Not suitable for children, babies and pets.", "Soft toy for babies")).contains("claim");
        String safe = "Food safe glaze. ";
        for (String description : new String[] {"Not suitable for dishwasher, microwave and oven.",
                "Do not use in: microwave, oven, or dishwasher.", "Neither dishwasher nor microwave safe.",
                "Hand wash only, avoid the dishwasher."}) {
            assertThat(about("Ceramic mug", safe + description, "Dishwasher safe mug")).as(description).contains("claim");
        }
        assertThat(about("Ceramic mug", safe + "Not suitable for dishwasher, microwave and oven.", "Microwave safe mug"))
                .contains("claim");
        for (String description : new String[] {"It is not, however, waterproof.", "Waterproof? Not really.",
                "Waterproof: No. 1 year warranty."}) {
            assertThat(about("Tote bag", description, "Waterproof tote bag")).as(description).contains("claim");
        }
        // a promise the listing makes, however it is worded, is not refused
        for (String description : new String[] {"Dishwasher, microwave and oven safe.", "Dishwasher & microwave safe.",
                "Safe for the dishwasher.", "Not only dishwasher safe but also microwave safe."}) {
            assertThat(about("Ceramic mug", description, "Dishwasher safe mug")).as(description).isNull();
        }
    }

    @Test
    void otherSpellingsAndClaimWordsAreRead() {
        for (String proposed : new String[] {"Silver ring lifetime guarantee", "Silver ring certificate authenticity",
                "Personalize silver ring", "Customize silver ring", "Embroidered silver ring", "Egyptian silver ring",
                "Swiss made silver ring", "Silver ring made in Turkey", "Weatherproof silver ring", "Non flammable silver ring",
                "XXXL silver ring", "Kosher silver ring", "Clinically proven silver ring", "dishwashersafe silver ring",
                "crueltyfree silver ring", "ecofriendly silver ring", "PFOA free silver ring", "Silver ring no assembly"}) {
            assertThat(about("Silver ring", "Hand wash only. Feel free to contact us. Made to order.", proposed))
                    .as(proposed).isNotNull();
        }
        assertThat(about("Ceramic coffee mug gift", "Made to order.", "Coffee mug made in U.S.A.")).contains("claim");
        assertThat(about("Ceramic coffee mug gift", "Made to order.", "Coffee mug made in US")).contains("claim");
        assertThat(retitled("Made in U.S.A. ceramic mug", "Made in USA ceramic mug")).isNull();
    }

    @Test
    void aNumberKeepsWhatItCounts() {
        assertThat(about("Ceramic coffee mug 11 oz gift", "Ships in 15 days.", "15 oz ceramic coffee mug")).contains("number");
        assertThat(about("Cotton socks gift for dad", "Returns accepted within 30 days. Also sold as a set.",
                "Set of 30 cotton socks")).contains("number");
        assertThat(retitled("11 oz mug, 3 pack", "3 oz mug 11 pack")).contains("number");
        assertThat(retitled("925 sterling silver ring", "Sterling silver ring 925")).isNull();
        assertThat(retitled("Ring size 10", "Size 10 ring")).isNull();
        assertThat(about("Ceramic mug", "Size: 10", "Ceramic mug size 10")).isNull();
        assertThat(about("Ceramic mug", "Not microwave safe, 11 or 15 oz.", "11 oz ceramic mug")).isNull();
    }

    @Test
    void variantsAndSlogansAreNotRefused() {
        assertThat(retitled("No Bad Days Cotton Shirt Gift", "Cotton Shirt No Bad Days")).isNull();
        assertThat(retitled("No Drill Bamboo Bathroom Shelf", "Bamboo Bathroom Shelf No Drill")).isNull();
        assertThat(retitled("Not Today Satan Ceramic Mug Gift", "Ceramic Mug Not Today Satan")).isNull();
        assertThat(about("Ceramic mug", "Don't miss this handmade ceramic mug.", "Handmade ceramic mug gift")).isNull();
        assertThat(retitled("Wooden serving tray", "Wood serving tray")).isNull();
        assertThat(retitled("Hand made tray", "Handmade tray")).isNull();
        assertThat(retitled("Personalised tray", "Personalized tray")).isNull();
        assertThat(retitled("Non toxic tray", "Nontoxic tray")).isNull();
        assertThat(retitled("Bag of 20 lb", "20 lbs bag")).isNull();
    }

    @Test
    void anUnclosedTagIsReadInLinearTime() {
        ObjectNode before = listing("Mug", "<a ".repeat(100_000) + "<br ".repeat(20_000));
        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> RewriteFacts.newWords(before, before));
    }

    /** The lines of {@code title | description | proposed title} that are not judged as {@code expected}; "\n" is a line break. */
    private static java.util.List<String> misjudged(boolean expected, String cases) {
        return cases.lines().filter(line -> {
            String[] field = line.split("\\|", -1);
            return (about(field[0].strip(), field[1].strip().replace("\\n", "\n"), field[2].strip()) == null) != expected;
        }).toList();
    }

    @Test
    void aDeniedWordIsNotStatedHoweverTheDenialIsWorded() {
        assertThat(misjudged(false, """
                Vinyl Wall Sign for the Garden | Not suitable for outdoor use. | Outdoor Vinyl Wall Sign
                Oat Soap Bar, not recommended for sensitive skin | | Sensitive Skin Oat Soap Bar
                Wooden Block Set Gift | Not suitable for toddlers. | Toddler Wooden Block Set
                Silicone Watch Band Strap | Not compatible with Apple Watch. | Apple Watch Band Strap
                Case does not fit iPhone 15 | | Case for iPhone
                Glass Baking Dish Set | Not for use in the oven. | Glass Oven Dish Set
                Braided Jute Rug for Home | Do not use outdoors. | Braided Jute Outdoor Rug
                Kraft Box for Storage | Not food safe. Not freezer safe. | Kraft Freezer Storage Box
                Magnetic Building Toy Gift Set | Unsuitable for children under 3. | Magnetic Toy for Children
                Strong Magnet Set for Office | Keep out of reach of children. | Magnet Set for Children
                Ceramic Frog Garden Decor Gift | This is not a toy. | Ceramic Frog Toy Gift
                Soft Plush Toy Gift Idea | Not suitable for babies, toddlers, pets. | Soft Plush Toy for Babies
                Soft Plush Toy Gift Idea | Not suitable for:\\n• babies.\\n• pets. | Soft Plush Toy for Pets
                Soft Plush Toy Gift Idea | <p>Not suitable for:</p><ul><li>babies</li><li>pets</li></ul> | Soft Plush Toy for Babies
                Ceramic Coffee Mug Gift | Do not use in:\\n- microwave\\n- dishwasher | Microwave Coffee Mug
                Ceramic Coffee Mug Gift | Q: Is it dishwasher safe?\\nA: No. | Dishwasher Safe Coffee Mug
                Ceramic Coffee Mug Gift | Is it dishwasher safe? No it is not. | Dishwasher Safe Coffee Mug
                Ceramic Coffee Mug Gift | Dishwasher safe? We don't recommend it. | Dishwasher Safe Coffee Mug
                Canvas Tote Bag Gift | Is it waterproof? Unfortunately it is not. | Waterproof Tote Bag
                Ceramic Coffee Mug Gift | Care\\n❌ Dishwasher safe | Dishwasher Safe Coffee Mug
                Ceramic Coffee Mug Gift | This mug isn&#39;t dishwasher safe. | Dishwasher Safe Coffee Mug
                Ceramic Coffee Mug Gift | This mug isn&rsquo;t dishwasher safe. | Dishwasher Safe Coffee Mug
                Metal Sign for Home | Not included:\\n- frame\\n- glue | Metal Sign with Frame
                Ceramic Planter Pot | No plants, soil or saucer included. | Ceramic Planter Pot with Saucer
                """)).isEmpty();
    }

    @Test
    void whatLimitsAMaterialStaysWithIt() {
        assertThat(misjudged(false, """
                Cotton Blend Tee for Men | A soft cotton blend. | Cotton Tee for Men
                Real Rose Dipped in 24K Gold | | 24K Gold Rose
                Gold Vermeil Ring for Her | | Gold Ring for Her
                Gold Electroplated Chain Necklace | | Gold Chain Necklace
                Sterling Silver Ring Plated in Gold | | Gold Ring
                Glass Pearl Earrings Gift | | Pearl Earrings Gift
                PVC Leather Tote Bag | | Leather Tote Bag
                Engineered Wood Wall Shelf | | Wood Wall Shelf
                Alloy Ring with Stone | Color: Gold | Gold Ring with Stone
                Gold Leaf Picture Frame | | Gold Picture Frame
                Gold Dipped Real Leaf Necklace | | Gold Leaf Necklace
                Gold Over Silver Ring | | Gold Silver Ring
                Faux Dark Brown Leather Journal | | Brown Leather Journal
                Faux Mongolian Sheep Fur Pillow | | Sheep Fur Pillow
                """)).isEmpty();
    }

    @Test
    void wordsTheListingSaysApartDoNotMakeAFactTogether() {
        assertThat(misjudged(false, """
                Unique Ceramic Mug Gift | Hand wash only. Made to order. | Handmade Ceramic Mug Gift
                Unique Ceramic Mug Gift | Hand wash only. Made to order. | Homemade Ceramic Mug Gift
                Natural Soap Bar Gift Idea | Handmade soap. Fast shipping within the USA. | Soap Bar Made in USA
                Ceramic Mug with Cat Art | Hand wash only. The paint lasts. | Hand Painted Cat Mug
                Leather Card Wallet Gift | Handmade in our studio. | US Made Leather Wallet
                Leather Card Wallet Gift | Handmade in our studio. | Leather Wallet Made in EU
                Paris Skyline Art Print Poster | A print of Paris, France. Made to order. | Art Print Made in France
                Elegant Summer Dress for Women | | Plus Size Summer Dress Women
                Running Shirt for Active Men | | Quick Dry Running Shirt
                Food Safe Ceramic Mug Gift Idea | The dishwasher may fade the print. | Ceramic Mug Safe for Dishwasher
                Food Safe Ceramic Mug Gift Idea | The dishwasher may fade the print. | Dishwasher Safe Mug
                Wooden Teether Safe to Chew Gift | A lovely baby shower present. | Teether Safe for Baby
                Ceramic Coffee Mug Gift Idea | Microwave safe. The dishwasher will fade the print. | Dishwasher and Microwave Safe Mug
                Water Resistant Coaster Set Gift | Avoid heat. | Heat and Water Resistant Coaster
                Water Resistant Fire Pit Cover | | Fire Resistant Pit Cover
                """)).isEmpty();
    }

    @Test
    void moreClaimWordsAndNumbersAreRead() {
        assertThat(misjudged(false, """
                Scented Candle in a Jar | | Soy Wax Candle in Jar
                Soft Throw Blanket for Sofa | | Fleece Throw Blanket for Sofa
                Engagement Ring Gift for Her | | Moissanite Engagement Ring
                Soft Cozy Blanket for Bed | | King Size Cozy Blanket
                Scented Candle Gift Idea | | Candle Trio Gift Idea
                Party Cups for Events | | Biodegradable Party Cups
                Dainty Silver Bracelet Gift | | Engravable Silver Bracelet Gift
                Bath Mat for Your Home Shower | | Anti-Slip Bath Mat Shower
                Scented Soap Bar Gift Set | Choose one of 3 scents. | Soap Bar Set of 3
                Scented Soap Bar Gift Set | Ships in 2 to 3 days. | Soap Bar Set of 3
                Ceramic Mug Gift Set | Set of 2 mugs, 12 oz each. | Ceramic Mug Set of 12
                3 Pack of 12 Hour Candles | | 12 Pack Candles
                2 Boxes of 50 Envelopes | | 50 Boxes Envelopes
                """)).isEmpty();
    }

    @Test
    void ordinaryReorderingAndShorteningIsNotRefused() {
        assertThat(misjudged(true, """
                No Soliciting Wooden Sign | A solid wood sign for your door. | Wooden No Soliciting Sign
                No Place Like Home Wooden Sign | | Wooden Sign No Place Like Home
                No Smoking Metal Sign for Door | | Metal No Smoking Door Sign
                Never Forget Ceramic Coffee Mug | | Ceramic Mug Never Forget
                No Assembly Required Wooden Shelf | | Wooden Shelf No Assembly Required
                Do Not Disturb Wooden Door Sign | | Wooden Do Not Disturb Sign
                No Nail Brass Picture Hanger | | Brass No Nail Picture Hanger
                Wireless Charger Not Included Phone Stand | | Phone Stand Wireless Charger Not Included
                Dusty Rose Linen Napkins Set | | Linen Napkins Dusty Rose Set
                Mountain Canvas Print Wall Art | | Mountain Canvas Wall Art
                Tempered Glass Screen Protector for Phone | | Screen Protector Tempered Glass
                Floral Cotton Print Summer Dress | | Floral Cotton Summer Dress
                Eco Bamboo Toothbrush Gift Set | | Bamboo Toothbrush Gift Set
                11 Ounce Ceramic Coffee Mug Gift | | 11 Oz Ceramic Coffee Mug
                Wooden Sign 12 Inch Round Decor | | 12" Round Wooden Sign
                1,000 Piece Jigsaw Puzzle | | 1000 Piece Jigsaw Puzzle
                100 Pieces Confetti Party Decor | | 100 Pcs Confetti Party Decor
                Customizable Wooden Name Sign Gift | | Custom Wooden Name Sign
                Nonna's Kitchen Sign Gift | | Kitchen Sign for Nonna
                Personalized Name Necklace with Engraving | | Engraved Name Necklace
                Dishwasher and Microwave Safe Mug | | Microwave and Dishwasher Safe Mug
                Cord Organizer Desk Gift Idea | No more tangled cords. | Cord Organizer and More
                Ceramic Mug | Safe for use in the microwave and dishwasher. | Dishwasher Safe Mug
                Ceramic Mug | Our mugs are made by hand. | Handmade Mug
                Ceramic Mug | Each mug is painted by hand. | Hand Painted Ceramic Mug
                Ceramic Mug | Handmade in the USA. | Handmade Mug Made in USA
                """)).isEmpty();
    }

    @Test
    void aTextThatOverflowedTheStackIsRead() {
        ObjectNode listing = listing("Mug", "1,".repeat(50_000) + "1 " + "a'".repeat(50_000) + "a " + "a.".repeat(50_000));

        assertTimeoutPreemptively(Duration.ofSeconds(10),
                () -> assertThat(RewriteFacts.problem("Mug", "Mug", RewriteFacts.facts(listing))).isNull());
    }

    @Test
    void theNewWordsAreThoseNoTextOfTheListingHad() {
        ObjectNode before = listing("Mug mug", "A blue mug.");
        ObjectNode after = before.deepCopy().put("title", "Plain blue mugs");

        assertThat(RewriteFacts.newWords(before, after)).containsExactly("plain");
    }
}
