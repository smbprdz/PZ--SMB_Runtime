package com.simbaproduz.smbruntime;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Strict JSON reader for the small signed manifests the host reads itself.
 * Objects become ordered maps, arrays lists, numbers their literal text,
 * and true, false and null their Java values. Duplicate keys, trailing data
 * and nesting deeper than {@link #MAX_DEPTH} are refused.
 */
final class SMBRuntimeJson {
    private static final int MAX_DEPTH = 16;

    private final String text;
    private int position;

    private SMBRuntimeJson(String text) {
        this.text = text;
    }

    static Object parse(String text) {
        if (text == null) {
            throw new IllegalArgumentException("json_missing");
        }
        SMBRuntimeJson parser = new SMBRuntimeJson(text);
        parser.skipWhitespace();
        Object value = parser.value(0);
        parser.skipWhitespace();
        if (parser.position != text.length()) {
            throw new IllegalArgumentException("json_trailing_data");
        }
        return value;
    }

    private Object value(int depth) {
        if (depth > MAX_DEPTH) {
            throw new IllegalArgumentException("json_too_deep");
        }
        if (position >= text.length()) {
            throw new IllegalArgumentException("json_truncated");
        }
        char current = text.charAt(position);
        return switch (current) {
            case '{' -> object(depth);
            case '[' -> array(depth);
            case '"' -> string();
            case 't' -> literal("true", Boolean.TRUE);
            case 'f' -> literal("false", Boolean.FALSE);
            case 'n' -> literal("null", null);
            default -> number();
        };
    }

    private Map<String, Object> object(int depth) {
        position++;
        LinkedHashMap<String, Object> result = new LinkedHashMap<>();
        skipWhitespace();
        if (peek('}')) {
            position++;
            return Collections.unmodifiableMap(result);
        }
        while (true) {
            skipWhitespace();
            if (!peek('"')) {
                throw new IllegalArgumentException("json_key_expected");
            }
            String key = string();
            skipWhitespace();
            expect(':');
            skipWhitespace();
            if (result.containsKey(key)) {
                throw new IllegalArgumentException("json_duplicate_key");
            }
            result.put(key, value(depth + 1));
            skipWhitespace();
            if (peek(',')) {
                position++;
                continue;
            }
            expect('}');
            return Collections.unmodifiableMap(result);
        }
    }

    private List<Object> array(int depth) {
        position++;
        ArrayList<Object> result = new ArrayList<>();
        skipWhitespace();
        if (peek(']')) {
            position++;
            return Collections.unmodifiableList(result);
        }
        while (true) {
            skipWhitespace();
            result.add(value(depth + 1));
            skipWhitespace();
            if (peek(',')) {
                position++;
                continue;
            }
            expect(']');
            return Collections.unmodifiableList(result);
        }
    }

    private String string() {
        expect('"');
        StringBuilder result = new StringBuilder();
        while (true) {
            if (position >= text.length()) {
                throw new IllegalArgumentException("json_unterminated_string");
            }
            char current = text.charAt(position++);
            if (current == '"') {
                return result.toString();
            }
            if (current < 0x20) {
                throw new IllegalArgumentException("json_control_character");
            }
            if (current != '\\') {
                result.append(current);
                continue;
            }
            if (position >= text.length()) {
                throw new IllegalArgumentException("json_unterminated_escape");
            }
            char escaped = text.charAt(position++);
            switch (escaped) {
                case '"', '\\', '/' -> result.append(escaped);
                case 'b' -> result.append('\b');
                case 'f' -> result.append('\f');
                case 'n' -> result.append('\n');
                case 'r' -> result.append('\r');
                case 't' -> result.append('\t');
                case 'u' -> {
                    if (position + 4 > text.length()) {
                        throw new IllegalArgumentException("json_bad_unicode_escape");
                    }
                    result.append((char) Integer.parseInt(
                            text.substring(position, position + 4), 16));
                    position += 4;
                }
                default -> throw new IllegalArgumentException("json_bad_escape");
            }
        }
    }

    private String number() {
        int start = position;
        while (position < text.length()
                && "+-0123456789.eE".indexOf(text.charAt(position)) >= 0) {
            position++;
        }
        if (start == position) {
            throw new IllegalArgumentException("json_unexpected_character");
        }
        return text.substring(start, position);
    }

    private Object literal(String word, Object value) {
        if (!text.startsWith(word, position)) {
            throw new IllegalArgumentException("json_bad_literal");
        }
        position += word.length();
        return value;
    }

    private boolean peek(char expected) {
        return position < text.length() && text.charAt(position) == expected;
    }

    private void expect(char expected) {
        if (!peek(expected)) {
            throw new IllegalArgumentException("json_expected_" + expected);
        }
        position++;
    }

    private void skipWhitespace() {
        while (position < text.length()) {
            char current = text.charAt(position);
            if (current != ' ' && current != '\t' && current != '\n'
                    && current != '\r') {
                return;
            }
            position++;
        }
    }
}
