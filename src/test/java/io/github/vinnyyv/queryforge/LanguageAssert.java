package io.github.vinnyyv.queryforge;

/** Whether the text is mostly English: the share of Han characters among (Han + Latin letters). Quoted non-English data values are allowed. */
public final class LanguageAssert {

    private LanguageAssert() {
    }

    public static double cjkRatio(String text) {
        if (text == null) {
            return 0;
        }
        long han = text.codePoints().filter(c -> c >= 0x4E00 && c <= 0x9FFF).count();
        long latin = text.codePoints().filter(c -> (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')).count();
        return han + latin == 0 ? 0 : (double) han / (han + latin);
    }

    public static boolean isMostlyEnglish(String text) {
        long latin = text == null ? 0 : text.codePoints().filter(Character::isLetter).filter(c -> c < 128).count();
        return latin >= 20 && cjkRatio(text) < 0.3;
    }
}
