package com.thanhdatpb.listingguard.trademark.index;

/** Shared planted marks for the capped phonetic recall test and the 3M benchmark. */
final class PhoneticRecallFixtures {

    static final String[] MARKS = {
            "NIKE", "APPLE", "COOL", "PHONE", "KODAK", "ADIDAS", "PEPSI", "REEBOK", "HERMES",
            "STARBUCKS", "GOOGLE", "AMAZON", "SAMSUNG", "CANON", "NOKIA", "PUMA", "PRADA", "CHANEL",
            "VERSACE", "LACOSTE", "TESLA", "INTEL", "CISCO", "ORACLE", "SPOTIFY", "NETFLIX", "TWITTER",
            "INSTAGRAM", "YOUTUBE", "PAYPAL", "EBAY", "SONY", "LEGO", "ROLEX", "CARTIER", "COLUMBIA",
            "CANDY", "CARGO", "CLOUD", "CROWN", "CRISP", "CRAFT", "CRYSTAL", "CLARA", "CLUB", "CLASS",
            "PHOENIX", "PHARMACY", "COACH", "CONVERSE"
    };

    static final String[] QUERIES = {
            "NYKE", "APLE", "KOOL", "FONE", "CODAK", "ADIDAZ", "PEPSY", "REEBOCK", "HERMEZ",
            "STARBOKS", "GOOGEL", "AMAZEN", "SAMSONG", "KANON", "NOKYA", "POOMA", "BRADA", "SHANEL",
            "VERSACI", "LACOST", "TEZLA", "INTAL", "KISCO", "ORAKLE", "SPOTIFI", "NETFLLIX", "TWITTR",
            "INSTAGRAN", "YOUTOOB", "PAYPEL", "EBAI", "ZONY", "LEGU", "ROLEKS", "KARTIER", "KOLUMBIA",
            "KANDY", "KARGO", "KLOUD", "KROWN", "KRISP", "KRAFT", "KRYSTAL", "KLARA", "KLUB", "KLASS",
            "FOENIX", "FARMACY", "KOACH", "KONVERSE"
    };

    static final int COUNT = MARKS.length;

    private PhoneticRecallFixtures() {
    }

    /** Places the planted records in the final 100 ids without replacing multi-token benchmark ids. */
    static int plantedIndexForId(int recordId, int markCount) {
        int first = markCount - 100;
        int offset = recordId - first;
        if (offset < 1 || offset > 99 || (offset & 1) == 0) {
            return -1;
        }
        int index = (offset - 1) / 2;
        return index < COUNT ? index : -1;
    }

    static int plantedRecordId(int index, int markCount) {
        return markCount - 100 + 1 + index * 2;
    }

    static String syntheticToken(long id) {
        long value = id % (26L * 26 * 26 * 26 * 26);
        StringBuilder token = new StringBuilder(6).append('k');
        token.append((char) ('a' + (int) (value / (26 * 26 * 26 * 26)) % 26));
        token.append((char) ('a' + (int) (value / (26 * 26 * 26)) % 26));
        token.append((char) ('a' + (int) (value / (26 * 26)) % 26));
        token.append((char) ('a' + (int) (value / 26) % 26));
        token.append((char) ('a' + (int) (value % 26)));
        return token.toString();
    }
}
