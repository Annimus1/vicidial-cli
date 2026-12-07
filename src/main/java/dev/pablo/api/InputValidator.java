package dev.pablo.api;

/**
 * Small, dependency-free validators shared by the command and repository
 * layers.
 *
 * <p>
 * Every user-supplied value is either encoded before it reaches a URL or form
 * (see {@link VicidialClientSingleton#safeEncode(String)}) or checked here.
 * Identifiers are restricted to a conservative allowlist, while free text only
 * rejects control characters and newlines, which cannot be represented safely
 * in the Vicidial query string or admin forms.
 * </p>
 */
public final class InputValidator {

    private static final String IDENTIFIER_REGEX = "[A-Za-z0-9_-]+";
    private static final String DIGITS_REGEX = "\\d+";

    private InputValidator() {
    }

    /**
     * Reports whether a value contains an ASCII control character, including
     * newlines and carriage returns.
     *
     * @param value the value to inspect
     * @return true when a control character is present
     */
    public static boolean hasControlCharacters(String value) {
        if (value == null) {
            return false;
        }

        return value.chars().anyMatch(c -> c < 0x20 || c == 0x7f);
    }

    /**
     * Checks that a value is a non-empty identifier built from letters, digits,
     * underscores and hyphens.
     *
     * @param value     the value to check
     * @param minLength minimum trimmed length
     * @param maxLength maximum trimmed length
     * @return true when the value is a valid identifier
     */
    public static boolean isValidIdentifier(String value, int minLength, int maxLength) {
        if (value == null) {
            return false;
        }

        String trimmed = value.trim();
        return trimmed.length() >= minLength
                && trimmed.length() <= maxLength
                && trimmed.matches(IDENTIFIER_REGEX);
    }

    /**
     * Checks that a value is a non-empty string of ASCII digits.
     *
     * @param value     the value to check
     * @param minLength minimum trimmed length
     * @param maxLength maximum trimmed length
     * @return true when the value is all digits and within bounds
     */
    public static boolean isValidDigits(String value, int minLength, int maxLength) {
        if (value == null) {
            return false;
        }

        String trimmed = value.trim();
        return trimmed.length() >= minLength
                && trimmed.length() <= maxLength
                && trimmed.matches(DIGITS_REGEX);
    }

    /**
     * Checks that a value is free text without control characters.
     *
     * @param value     the value to check
     * @param maxLength maximum allowed length
     * @return true when the value is safe to send
     */
    public static boolean isValidText(String value, int maxLength) {
        if (value == null) {
            return false;
        }

        return value.length() <= maxLength && !hasControlCharacters(value);
    }

    /**
     * Checks an optional free-text value.
     *
     * @param value     the value to check
     * @param maxLength maximum allowed length
     * @return true when the value is absent or safe to send
     */
    public static boolean isValidOptionalText(String value, int maxLength) {
        return value == null || value.isEmpty() || isValidText(value, maxLength);
    }

    /**
     * Trims a value, treating null as an empty string.
     *
     * @param value the value to trim
     * @return the trimmed value, never null
     */
    public static String trim(String value) {
        return value == null ? "" : value.trim();
    }
}
