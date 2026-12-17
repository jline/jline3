/*
 * Copyright (c) the original author(s).
 *
 * This software is distributable under the BSD license. See the terms of the
 * BSD license in the documentation provided with this software.
 *
 * https://opensource.org/licenses/BSD-3-Clause
 */
package org.jline.console.impl;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

import org.jline.terminal.Terminal;
import org.jline.terminal.TerminalBuilder;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Regression tests for {@link DefaultPrinter}.
 */
class DefaultPrinterTest {

    /**
     * Verifies that {@code isQuotedString} completes in constant time, even for
     * pathological inputs that would cause catastrophic backtracking with the
     * old regex-based implementation.
     *
     * @see <a href="https://github.com/jline/jline3/pull/2247">PR #2247</a>
     */
    @Test
    void isQuotedStringDoesNotBacktrack() throws Exception {
        Method m = DefaultPrinter.class.getDeclaredMethod("isQuotedString", String.class);
        m.setAccessible(true);

        // A pathological input for the old regex "\"(\\.|[^\"])*\"|'(\\.|[^'])*'"
        // With the regex, this causes exponential backtracking.  With the O(1)
        // char-check it returns instantly.
        char[] chars = new char[50_001];
        Arrays.fill(chars, '.');
        chars[0] = '"';
        String pathological = new String(chars);

        assertTimeoutPreemptively(Duration.ofMillis(100), () -> {
            boolean result = (boolean) m.invoke(null, pathological);
            // Not a valid quoted string (no closing quote)
            assertFalse(result);
        });
    }

    @Test
    void isQuotedStringBasicCases() throws Exception {
        Method m = DefaultPrinter.class.getDeclaredMethod("isQuotedString", String.class);
        m.setAccessible(true);

        // Double-quoted
        assertTrue((boolean) m.invoke(null, "\"hello\""));
        // Single-quoted
        assertTrue((boolean) m.invoke(null, "'hello'"));
        // Minimal quoted strings
        assertTrue((boolean) m.invoke(null, "\"\""));
        assertTrue((boolean) m.invoke(null, "''"));
        // Not quoted
        assertFalse((boolean) m.invoke(null, "hello"));
        assertFalse((boolean) m.invoke(null, "\""));
        assertFalse((boolean) m.invoke(null, "'"));
        assertFalse((boolean) m.invoke(null, ""));
        // Mismatched quotes
        assertFalse((boolean) m.invoke(null, "\"hello'"));
        assertFalse((boolean) m.invoke(null, "'hello\""));
        // Embedded quotes (intentional relaxation — accepted by the new implementation)
        assertTrue((boolean) m.invoke(null, "\"a\"b\""));
    }

    /**
     * A value printed by {@code prnt} may come from data the user did not type, for example a
     * JSON file read with {@code slurp}.  Control characters in such a value must not reach the
     * terminal, where they would be interpreted as escape sequences.
     */
    @Test
    void printedValuesCannotEmitEscapeSequences() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (Terminal terminal = TerminalBuilder.builder()
                .dumb(true)
                .encoding(StandardCharsets.UTF_8)
                .streams(new ByteArrayInputStream(new byte[0]), out)
                .build()) {
            DefaultPrinter printer = new TestPrinter(terminal);

            Map<String, Object> map = new LinkedHashMap<>();
            map.put("name\u001b]0;from-key\u0007", "value\u001b]0;from-value\u0007");
            printer.println(map);
            printer.println("plain\u001b]0;from-string\u0007string");
            printer.println(Arrays.asList("first\u001b]0;from-list\u0007item", "second"));
            terminal.flush();

            String printed = out.toString(StandardCharsets.UTF_8);
            // the terminal still gets the printer's own SGR styling, but none of the data's
            // escape sequences
            assertFalse(printed.contains("\u001b]0;"), "OSC sequence reached the terminal: " + printed);
            assertFalse(printed.indexOf('\u0007') >= 0, "bell character reached the terminal: " + printed);
            // the text around the control characters is still printed
            assertTrue(printed.contains("from-key"));
            assertTrue(printed.contains("from-value"));
            assertTrue(printed.contains("from-string"));
            assertTrue(printed.contains("from-list"));
        }
    }

    @Test
    void replaceControlCharsKeepsTabsAndPrintableText() throws Exception {
        Method m = DefaultPrinter.class.getDeclaredMethod("replaceControlChars", String.class);
        m.setAccessible(true);

        // printable text, including non-ASCII, is returned unchanged
        assertEquals("caf\u00e9 \u4f60\u597d", m.invoke(null, "caf\u00e9 \u4f60\u597d"));
        // tabs are kept, the table and list layout relies on them
        assertEquals("a\tb", m.invoke(null, "a\tb"));
        // C0, DEL and the 8-bit C1 introducers are replaced one column for one column
        assertEquals("\u241b\u2407", m.invoke(null, "\u001b\u0007"));
        assertEquals("\u2421", m.invoke(null, "\u007f"));
        assertEquals("\ufffd", m.invoke(null, "\u009b"));
    }

    private static class TestPrinter extends DefaultPrinter {
        private final Terminal terminal;

        TestPrinter(Terminal terminal) {
            super(null);
            this.terminal = terminal;
        }

        @Override
        protected Terminal terminal() {
            return terminal;
        }
    }
}
