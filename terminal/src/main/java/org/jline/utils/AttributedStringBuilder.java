/*
 * Copyright (c) the original author(s).
 *
 * This software is distributable under the BSD license. See the terms of the
 * BSD license in the documentation provided with this software.
 *
 * https://opensource.org/licenses/BSD-3-Clause
 */
package org.jline.utils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A mutable builder for creating styled text strings with ANSI attributes.
 *
 * <p>
 * The AttributedStringBuilder class provides a mutable implementation of AttributedCharSequence
 * for constructing styled text strings. It allows for dynamic building of attributed strings
 * by appending characters, strings, or other attributed strings with various styles.
 * </p>
 *
 * <p>
 * This class is similar to StringBuilder but with added support for ANSI style attributes.
 * It provides methods for appending text with different styles, manipulating the content,
 * and converting the result to an immutable AttributedString when building is complete.
 * </p>
 *
 * <p>
 * Key features include:
 * </p>
 * <ul>
 *   <li>Append operations with different styles</li>
 *   <li>Tab expansion with configurable tab stops</li>
 *   <li>Style manipulation (foreground/background colors, bold, underline, etc.)</li>
 *   <li>Regular expression based styling</li>
 *   <li>Alternative character set support</li>
 * </ul>
 *
 * <p>
 * This class is commonly used for building complex styled output for terminal applications,
 * such as syntax highlighting, interactive prompts, and formatted displays.
 * </p>
 *
 * @see AttributedCharSequence
 * @see AttributedString
 * @see AttributedStyle
 */
public class AttributedStringBuilder extends AttributedCharSequence implements Appendable {

    private char[] buffer;
    private long[] style;
    private int length;
    private TabStops tabs = new TabStops(0);
    private char[] altIn;
    private char[] altOut;
    private boolean inAltCharset;
    private int lastLineLength = 0;
    private AttributedStyle current = AttributedStyle.DEFAULT;

    /**
     * Creates an AttributedString by appending multiple character sequences.
     *
     * <p>
     * This static utility method creates a new AttributedString by appending
     * all the specified character sequences. It is a convenient way to concatenate
     * multiple strings or AttributedStrings into a single AttributedString.
     * </p>
     *
     * @param strings the character sequences to append
     * @return a new AttributedString containing all the appended sequences
     */
    public static AttributedString append(CharSequence... strings) {
        AttributedStringBuilder sb = new AttributedStringBuilder();
        for (CharSequence s : strings) {
            sb.append(s);
        }
        return sb.toAttributedString();
    }

    /**
     * Creates a new AttributedStringBuilder with the default initial capacity.
     *
     * <p>
     * This constructor creates a new AttributedStringBuilder with an initial
     * capacity of 64 characters. The builder will automatically grow as needed
     * when more characters are appended.
     * </p>
     */
    public AttributedStringBuilder() {
        this(64);
    }

    /**
     * Creates a new AttributedStringBuilder with the specified initial capacity.
     *
     * <p>
     * This constructor creates a new AttributedStringBuilder with the specified
     * initial capacity. The builder will automatically grow as needed when more
     * characters are appended.
     * </p>
     *
     * @param capacity the initial capacity of the builder
     */
    public AttributedStringBuilder(int capacity) {
        buffer = new char[capacity];
        style = new long[capacity];
        length = 0;
    }

    /**
     * Returns the length of this attributed string builder.
     *
     * <p>
     * This method returns the number of characters in this attributed string builder.
     * </p>
     *
     * @return the number of characters in this attributed string builder
     */
    @Override
    public int length() {
        return length;
    }

    /**
     * Returns the character at the specified index in this attributed string builder.
     *
     * <p>
     * This method returns the character at the specified index in this
     * attributed string builder.
     * </p>
     *
     * @param index the index of the character to return
     * @return the character at the specified index
     * @throws IndexOutOfBoundsException if the index is out of range
     */
    @Override
    public char charAt(int index) {
        return buffer[index];
    }

    /**
     * Returns the style at the specified index in this attributed string builder.
     *
     * <p>
     * This method returns the AttributedStyle object associated with the
     * character at the specified index in this attributed string builder.
     * </p>
     *
     * @param index the index of the character whose style to return
     * @return the style at the specified index
     * @throws IndexOutOfBoundsException if the index is out of range
     */
    @Override
    public AttributedStyle styleAt(int index) {
        return new AttributedStyle(style[index], style[index]);
    }

    /**
     * Returns the style code at the specified index in this attributed string builder.
     *
     * <p>
     * This method returns the raw style code (as a long value) associated with the
     * character at the specified index in this attributed string builder.
     * </p>
     *
     * @param index the index of the character whose style code to return
     * @return the style code at the specified index
     * @throws IndexOutOfBoundsException if the index is out of range
     */
    @Override
    long styleCodeAt(int index) {
        return style[index];
    }

    /**
     * Returns the character buffer for this attributed string builder.
     *
     * <p>
     * This method is used internally by the AttributedCharSequence implementation
     * to access the underlying character buffer.
     * </p>
     *
     * @return the character buffer
     */
    @Override
    protected char[] buffer() {
        return buffer;
    }

    @Override
    long[] styleBuffer() {
        return style;
    }

    /**
     * Returns the offset in the buffer where this attributed string builder starts.
     *
     * <p>
     * This method is used internally by the AttributedCharSequence implementation
     * to determine the starting position in the buffer. For AttributedStringBuilder,
     * this is always 0 since the builder uses the entire buffer.
     * </p>
     *
     * @return the offset in the buffer (always 0 for AttributedStringBuilder)
     */
    @Override
    protected int offset() {
        return 0;
    }

    /**
     * Returns a new AttributedString that is a subsequence of this attributed string builder.
     *
     * <p>
     * This method returns a new AttributedString that contains the characters and
     * styles from this attributed string builder starting at the specified start index
     * (inclusive) and ending at the specified end index (exclusive).
     * </p>
     *
     * @param start the start index, inclusive
     * @param end the end index, exclusive
     * @return the specified subsequence with its attributes
     * @throws IndexOutOfBoundsException if start or end are negative,
     *         if end is greater than length(), or if start is greater than end
     */
    @Override
    public AttributedString subSequence(int start, int end) {
        return new AttributedString(
                Arrays.copyOfRange(buffer, start, end), Arrays.copyOfRange(style, start, end), 0, end - start);
    }

    /**
     * Appends the specified character sequence to this builder.
     *
     * <p>
     * This method appends the specified character sequence to this builder,
     * applying the current style to all characters. If the character sequence
     * is null, the string "null" is appended, as required by the Appendable interface.
     * </p>
     *
     * @param csq the character sequence to append, or null
     * @return this builder
     */
    @Override
    public AttributedStringBuilder append(CharSequence csq) {
        if (csq == null) {
            csq = "null"; // Required by Appendable.append
        }
        return append(new AttributedString(csq, current));
    }

    /**
     * Appends a subsequence of the specified character sequence to this builder.
     *
     * <p>
     * This method appends a subsequence of the specified character sequence to this builder,
     * applying the current style to all characters. If the character sequence
     * is null, the string "null" is appended, as required by the Appendable interface.
     * </p>
     *
     * @param csq the character sequence to append, or null
     * @param start the index of the first character to append
     * @param end the index after the last character to append
     * @return this builder
     * @throws IndexOutOfBoundsException if start or end are negative, or if
     *         end is greater than csq.length(), or if start is greater than end
     */
    @Override
    public AttributedStringBuilder append(CharSequence csq, int start, int end) {
        if (csq == null) {
            csq = "null"; // Required by Appendable.append
        }
        return append(csq.subSequence(start, end));
    }

    /**
     * Appends the specified character to this builder.
     *
     * <p>
     * This method appends the specified character to this builder,
     * applying the current style to the character.
     * </p>
     *
     * @param c the character to append
     * @return this builder
     */
    @Override
    public AttributedStringBuilder append(char c) {
        return append(Character.toString(c));
    }

    /**
     * Appends the specified Unicode code point to this builder.
     *
     * <p>
     * This method appends the specified code point to this builder,
     * applying the current style. For supplementary code points (above U+FFFF),
     * the high and low surrogate chars are both appended with the same style.
     * This avoids the temporary {@code String} and {@code char[]} allocation
     * that {@code append(new String(Character.toChars(cp)))} would require.
     * </p>
     *
     * @param codePoint the Unicode code point to append
     * @return this builder
     * @throws IllegalArgumentException if codePoint is not a valid Unicode code point
     */
    public AttributedStringBuilder appendCodePoint(int codePoint) {
        if (Character.isBmpCodePoint(codePoint)) {
            return append((char) codePoint);
        }
        if (!Character.isValidCodePoint(codePoint)) {
            throw new IllegalArgumentException("Not a valid Unicode code point: 0x" + Integer.toHexString(codePoint));
        }
        // Supplementary code point: append the surrogate pair directly
        long s = current.getStyle();
        ensureCapacity(length + 2);
        buffer[length] = Character.highSurrogate(codePoint);
        style[length] = s;
        length++;
        lastLineLength++;
        buffer[length] = Character.lowSurrogate(codePoint);
        style[length] = s;
        length++;
        lastLineLength++;
        return this;
    }

    /**
     * Appends the specified character to this builder multiple times.
     *
     * <p>
     * This method appends the specified character to this builder the specified
     * number of times, applying the current style to all characters.
     * </p>
     *
     * @param c the character to append
     * @param repeat the number of times to append the character
     * @return this builder
     */
    public AttributedStringBuilder append(char c, int repeat) {
        AttributedString s = new AttributedString(Character.toString(c), current);
        while (repeat-- > 0) {
            append(s);
        }
        return this;
    }

    /**
     * Appends the specified character sequence to this builder with the specified style.
     *
     * <p>
     * This method appends the specified character sequence to this builder,
     * applying the specified style to all characters. This allows appending text
     * with a style different from the current style without changing the current style.
     * </p>
     *
     * @param csq the character sequence to append
     * @param style the style to apply to the appended characters
     * @return this builder
     */
    public AttributedStringBuilder append(CharSequence csq, AttributedStyle style) {
        return append(new AttributedString(csq, style));
    }

    /**
     * Sets the current style for this builder.
     *
     * <p>
     * This method sets the current style for this builder, which will be applied
     * to all characters appended after this call (until the style is changed again).
     * </p>
     *
     * @param style the new current style
     * @return this builder
     */
    public AttributedStringBuilder style(AttributedStyle style) {
        current = style;
        return this;
    }

    /**
     * Updates the current style for this builder using a function.
     *
     * <p>
     * This method updates the current style for this builder by applying the
     * specified function to the current style. This allows for fluent style
     * modifications without creating intermediate style objects.
     * </p>
     *
     * <p>Example usage:</p>
     * <pre>
     * builder.style(s -> s.bold().foreground(AttributedStyle.RED));
     * </pre>
     *
     * @param style the function to apply to the current style
     * @return this builder
     */
    public AttributedStringBuilder style(Function<AttributedStyle, AttributedStyle> style) {
        current = style.apply(current);
        return this;
    }

    /**
     * Appends the specified character sequence with a temporarily modified style.
     *
     * <p>
     * This method temporarily modifies the current style using the specified function,
     * appends the specified character sequence with that style, and then restores
     * the original style. This allows for appending styled text without permanently
     * changing the current style.
     * </p>
     *
     * @param style the function to apply to the current style
     * @param cs the character sequence to append
     * @return this builder
     */
    public AttributedStringBuilder styled(Function<AttributedStyle, AttributedStyle> style, CharSequence cs) {
        return styled(style, sb -> sb.append(cs));
    }

    /**
     * Appends the specified character sequence with the specified style.
     *
     * <p>
     * This method temporarily sets the current style to the specified style,
     * appends the specified character sequence with that style, and then restores
     * the original style. This allows for appending styled text without permanently
     * changing the current style.
     * </p>
     *
     * @param style the style to use
     * @param cs the character sequence to append
     * @return this builder
     */
    public AttributedStringBuilder styled(AttributedStyle style, CharSequence cs) {
        return styled(s -> style, sb -> sb.append(cs));
    }

    /**
     * Performs operations with a temporarily modified style.
     *
     * <p>
     * This method temporarily modifies the current style using the specified function,
     * performs the operations specified by the consumer with that style, and then
     * restores the original style. This allows for performing complex styling
     * operations without permanently changing the current style.
     * </p>
     *
     * <p>Example usage:</p>
     * <pre>
     * builder.styled(s -> s.bold().foreground(AttributedStyle.RED),
     *               sb -> sb.append("Error: ").append(errorMessage));
     * </pre>
     *
     * @param style the function to apply to the current style
     * @param consumer the consumer that performs operations on this builder
     * @return this builder
     */
    public AttributedStringBuilder styled(
            Function<AttributedStyle, AttributedStyle> style, Consumer<AttributedStringBuilder> consumer) {
        AttributedStyle prev = current;
        current = style.apply(prev);
        consumer.accept(this);
        current = prev;
        return this;
    }

    /**
     * Returns the current style for this builder.
     *
     * <p>
     * This method returns the current style for this builder, which is applied
     * to all characters appended after the style was set (until the style is changed).
     * </p>
     *
     * @return the current style
     */
    public AttributedStyle style() {
        return current;
    }

    /**
     * Appends the specified AttributedString to this builder.
     *
     * <p>
     * This method appends the specified AttributedString to this builder,
     * preserving its character attributes. The current style is applied to
     * any attributes that are not explicitly set in the AttributedString.
     * </p>
     *
     * @param str the AttributedString to append
     * @return this builder
     */
    public AttributedStringBuilder append(AttributedString str) {
        return append((AttributedCharSequence) str, 0, str.length());
    }

    /**
     * Appends a subsequence of the specified AttributedString to this builder.
     *
     * <p>
     * This method appends a subsequence of the specified AttributedString to this builder,
     * preserving its character attributes. The current style is applied to
     * any attributes that are not explicitly set in the AttributedString.
     * </p>
     *
     * @param str the AttributedString to append
     * @param start the index of the first character to append
     * @param end the index after the last character to append
     * @return this builder
     * @throws IndexOutOfBoundsException if start or end are negative, or if
     *         end is greater than str.length(), or if start is greater than end
     */
    public AttributedStringBuilder append(AttributedString str, int start, int end) {
        return append((AttributedCharSequence) str, start, end);
    }

    /**
     * Appends the specified AttributedCharSequence to this builder.
     *
     * <p>
     * This method appends the specified AttributedCharSequence to this builder,
     * preserving its character attributes. The current style is applied to
     * any attributes that are not explicitly set in the AttributedCharSequence.
     * </p>
     *
     * @param str the AttributedCharSequence to append
     * @return this builder
     */
    public AttributedStringBuilder append(AttributedCharSequence str) {
        return append(str, 0, str.length());
    }

    /**
     * Appends a subsequence of the specified AttributedCharSequence to this builder.
     *
     * <p>
     * This method appends a subsequence of the specified AttributedCharSequence to this builder,
     * preserving its character attributes. The current style is applied to
     * any attributes that are not explicitly set in the AttributedCharSequence.
     * </p>
     *
     * <p>
     * If the sequence contains tab characters and tab stops are defined, the tabs
     * will be expanded according to the current tab stop settings.
     * </p>
     *
     * @param str the AttributedCharSequence to append
     * @param start the index of the first character to append
     * @param end the index after the last character to append
     * @return this builder
     * @throws IndexOutOfBoundsException if start or end are negative, or if
     *         end is greater than str.length(), or if start is greater than end
     */
    public AttributedStringBuilder append(AttributedCharSequence str, int start, int end) {
        ensureCapacity(length + end - start);
        for (int i = start; i < end; i++) {
            char c = str.charAt(i);
            long s = str.styleCodeAt(i) & ~current.getMask() | current.getStyle();
            if (tabs.defined() && c == '\t') {
                insertTab(new AttributedStyle(s, 0));
            } else {
                ensureCapacity(length + 1);
                buffer[length] = c;
                style[length] = s;
                if (c == '\n') {
                    lastLineLength = 0;
                } else {
                    lastLineLength++;
                }
                length++;
            }
        }
        return this;
    }

    protected void ensureCapacity(int nl) {
        if (nl > buffer.length) {
            int s = Math.max(buffer.length, 1);
            while (s <= nl) {
                s *= 2;
            }
            buffer = Arrays.copyOf(buffer, s);
            style = Arrays.copyOf(style, s);
        }
    }

    /**
     * Appends the specified ANSI-encoded string to this builder.
     *
     * <p>
     * This method parses the ANSI escape sequences in the input string and
     * appends the text with the corresponding styles to this builder.
     * This is useful for converting ANSI-colored output from external commands
     * into styled text.
     * </p>
     *
     * <p>
     * This method is equivalent to {@link #ansiAppend(String)} but returns void.
     * </p>
     *
     * @param ansi the ANSI-encoded string to parse and append
     * @see #ansiAppend(String)
     */
    public void appendAnsi(String ansi) {
        ansiAppend(ansi);
    }

    /**
     * Appends the specified ANSI-encoded string to this builder.
     *
     * <p>
     * This method parses the ANSI escape sequences in the input string and
     * appends the text with the corresponding styles to this builder.
     * This is useful for converting ANSI-colored output from external commands
     * into styled text.
     * </p>
     *
     * <p>
     * The method recognizes standard ANSI SGR (Select Graphic Rendition) sequences
     * for text attributes (bold, underline, etc.) and colors (foreground and background).
     * </p>
     *
     * @param ansi the ANSI-encoded string to parse and append
     * @return this builder
     */
    public AttributedStringBuilder ansiAppend(String ansi) {
        int ansiStart = 0;
        int ansiState = 0;
        int altMatched = 0; // characters of a compound alt charset capability consumed so far
        boolean nonSgrSeen = false;
        boolean belTerminatesString = false; // BEL (0x07) only terminates OSC, not DCS/SOS/PM/APC
        ensureCapacity(length + ansi.length());
        for (int i = 0; i < ansi.length(); i++) {
            char c = ansi.charAt(i);
            if ((ansiState == 0 || ansiState == 1 || ansiState == 5) && c == 27) {
                // A second ESC restarts the escape sequence, as it does on a terminal, also after
                // intermediate bytes (ESC ( ESC ] ...). Flushing the first one would leave
                // ESC ESC ] ... in the output, which is still read as OSC.
                ansiState = 1;
                altMatched = 0;
            } else if ((ansiState == 1 && c == '[')
                    || ((ansiState == 0 || ansiState == 1 || ansiState == 5) && c == 0x9b)) {
                // ESC [ or its single-character 8-bit form CSI (U+009B)
                ansiState = 2;
                ansiStart = i + 1;
                nonSgrSeen = false;
                altMatched = 0;
            } else if (ansiState == 2) {
                if (c == 27) {
                    // ESC aborts the current CSI and starts a new escape sequence
                    ansiState = 1;
                    nonSgrSeen = false;
                } else if (c == 0x9d || c == 0x90 || c == 0x98 || c == 0x9e || c == 0x9f) {
                    // 8-bit C1 string introducer arriving mid-CSI: abort the CSI and enter the
                    // string-discard state so the full payload is consumed through its terminator.
                    belTerminatesString = c == 0x9d; // BEL only terminates OSC (U+009D)
                    ansiState = 3;
                } else if (c == 'm' && !nonSgrSeen) {
                    String[] params = ansi.substring(ansiStart, i).split(";");
                    int j = 0;
                    while (j < params.length) {
                        int ansiParam;
                        try {
                            ansiParam = params[j].isEmpty() ? 0 : Integer.parseInt(params[j]);
                        } catch (NumberFormatException e) {
                            j++;
                            continue;
                        }
                        switch (ansiParam) {
                            case 0:
                                current = AttributedStyle.DEFAULT;
                                break;
                            case 1:
                                current = current.bold();
                                break;
                            case 2:
                                current = current.faint();
                                break;
                            case 3:
                                current = current.italic();
                                break;
                            case 4:
                                current = current.underline();
                                break;
                            case 5:
                                current = current.blink();
                                break;
                            case 7:
                                current = current.inverse();
                                break;
                            case 8:
                                current = current.conceal();
                                break;
                            case 9:
                                current = current.crossedOut();
                                break;
                            case 22:
                                current = current.boldOff().faintOff();
                                break;
                            case 23:
                                current = current.italicOff();
                                break;
                            case 24:
                                current = current.underlineOff();
                                break;
                            case 25:
                                current = current.blinkOff();
                                break;
                            case 27:
                                current = current.inverseOff();
                                break;
                            case 28:
                                current = current.concealOff();
                                break;
                            case 29:
                                current = current.crossedOutOff();
                                break;
                            case 30:
                            case 31:
                            case 32:
                            case 33:
                            case 34:
                            case 35:
                            case 36:
                            case 37:
                                current = current.foreground(ansiParam - 30);
                                break;
                            case 39:
                                current = current.foregroundOff();
                                break;
                            case 40:
                            case 41:
                            case 42:
                            case 43:
                            case 44:
                            case 45:
                            case 46:
                            case 47:
                                current = current.background(ansiParam - 40);
                                break;
                            case 49:
                                current = current.backgroundOff();
                                break;
                            case 38:
                            case 48:
                                if (j + 1 < params.length) {
                                    int jBefore = j;
                                    try {
                                        int ansiParam2 = Integer.parseInt(params[++j]);
                                        if (ansiParam2 == 2) {
                                            // RGB: consume r, g, b
                                            if (j + 3 < params.length) {
                                                int r = Integer.parseInt(params[++j]);
                                                int g = Integer.parseInt(params[++j]);
                                                int b = Integer.parseInt(params[++j]);
                                                if (ansiParam == 38) {
                                                    current = current.foreground(r, g, b);
                                                } else {
                                                    current = current.background(r, g, b);
                                                }
                                            } else {
                                                // Incomplete RGB group: advance past all remaining
                                                // params so they are not misinterpreted as standalone
                                                // SGR parameters (e.g. ESC[38;2;1;2m).
                                                j = params.length - 1;
                                            }
                                        } else if (ansiParam2 == 5) {
                                            // indexed: consume col
                                            if (j + 1 < params.length) {
                                                int col = Integer.parseInt(params[++j]);
                                                if (ansiParam == 38) {
                                                    current = current.foreground(col);
                                                } else {
                                                    current = current.background(col);
                                                }
                                            }
                                        }
                                    } catch (NumberFormatException e) {
                                        // Malformed extended-color sub-parameters: skip all
                                        // components that belong to this color group so they
                                        // are not misinterpreted as standalone SGR parameters.
                                        // We can determine the expected sub-param count from
                                        // the mode byte (params[jBefore+1]) if it was parseable.
                                        // If the mode byte itself failed, fall back to jBefore.
                                        try {
                                            int mode = Integer.parseInt(params[jBefore + 1]);
                                            if (mode == 2) {
                                                // RGB: up to 3 more after the mode byte
                                                j = Math.min(jBefore + 4, params.length - 1);
                                            } else if (mode == 5) {
                                                // indexed: 1 more after the mode byte
                                                j = Math.min(jBefore + 2, params.length - 1);
                                            } else {
                                                j = jBefore + 1;
                                            }
                                        } catch (NumberFormatException e2) {
                                            // Mode byte itself is malformed (e.g. empty string);
                                            // advance past both the 38/48 trigger and the mode byte
                                            // so the loop does not retry the same parameter or
                                            // misparse the empty mode as SGR 0.
                                            j = jBefore + 1;
                                        }
                                    }
                                }
                                break;
                            case 90:
                            case 91:
                            case 92:
                            case 93:
                            case 94:
                            case 95:
                            case 96:
                            case 97:
                                current = current.foreground(ansiParam - 90 + 8);
                                break;
                            case 100:
                            case 101:
                            case 102:
                            case 103:
                            case 104:
                            case 105:
                            case 106:
                            case 107:
                                current = current.background(ansiParam - 100 + 8);
                                break;
                        }
                        j++;
                    }
                    ansiState = 0;
                } else if (!(c >= '0' && c <= '9' || c == ';')) {
                    // This is not a SGR code (could be a private-mode or other CSI sequence,
                    // e.g. ESC [ ? 25 l). Consume through the final byte (0x40–0x7E per ECMA-48)
                    // rather than resetting immediately; otherwise private-mode parameter bytes
                    // such as '?' reset the state and the remaining bytes leak into the output.
                    if (c >= 0x40 && c <= 0x7e) {
                        ansiState = 0;
                        nonSgrSeen = false;
                    } else {
                        nonSgrSeen = true;
                    }
                }
            } else if ((ansiState == 1 && (c == ']' || c == 'P' || c == 'X' || c == '^' || c == '_'))
                    || ((ansiState == 0 || ansiState == 1 || ansiState == 5)
                            && (c == 0x9d || c == 0x90 || c == 0x98 || c == 0x9e || c == 0x9f))) {
                // OSC (]), DCS (P), SOS (X), PM (^) or APC (_) introducer, either as ESC + char or
                // as the single-character 8-bit C1 form (U+009D, U+0090, U+0098, U+009E, U+009F).
                // The 8-bit C1 form is also recognised when ansiState == 1 (after ESC) or 5 (after
                // ESC and intermediate bytes): the C1 introducer takes over from the pending ESC
                // instead of the pending bytes being emitted.
                // These carry a string payload terminated by ST (ESC \\ or U+009C) — and for OSC
                // additionally by BEL (xterm convention) — and can drive the
                // terminal itself (set the window title, write the clipboard via OSC 52, ...). When
                // the text is untrusted (a file shown in Less, a completion candidate) that payload
                // must not reach the terminal, so drop the whole sequence instead of emitting it.
                belTerminatesString = c == ']' || c == 0x9d; // BEL only terminates OSC
                ansiState = 3;
                altMatched = 0;
            } else if (ansiState == 3) {
                if (c == 0x9c || (belTerminatesString && c == 7)) {
                    belTerminatesString = false;
                    ansiState = 0; // 8-bit ST (U+009C) or BEL (for OSC only) terminates the string
                } else if (c == 27) {
                    ansiState = 4; // possible ST: ESC \\
                }
            } else if (ansiState == 4) {
                // ESC was seen inside a string sequence (state 3); determine what follows.
                // Note: ESC [ inside an OSC/DCS string payload is payload data per ECMA-48 §5.6,
                // not a CSI introducer — treating it as CSI would let injected SGR/CSI commands
                // escape the string boundary and reach the terminal.
                if (c == '\\' || c == 0x9c || (belTerminatesString && c == 7)) {
                    belTerminatesString = false;
                    ansiState = 0; // ST (ESC \), 8-bit ST, or BEL terminates the string
                } else if (c == ']' || c == 'P' || c == 'X' || c == '^' || c == '_') {
                    belTerminatesString = c == ']'; // nested string introducer — track OSC type
                    ansiState = 3; // ESC + string introducer — nested string, keep discarding
                } else if (c == 27) {
                    ansiState = 4; // another ESC — remain in ESC-within-string state
                } else {
                    ansiState = 3; // any other byte (including '[' = CSI): not an ST, return to string-discard
                }
            } else if ((ansiState == 1 || ansiState == 5) && c >= 0x20 && c <= 0x7e) {
                // Any other escape sequence (ECMA-35): ESC, zero or more intermediate bytes in
                // 0x20-0x2F and a final byte in 0x30-0x7E, such as ESC c (reset the terminal),
                // ESC Z (identify, the answer is injected into stdin), ESC # 8 (fill the screen)
                // or ESC ( 0 (designate the line drawing set). They drive the terminal like CSI
                // and the string sequences do, so they are dropped as well. The one sequence pair
                // that matters for the text, the terminal's enter/exit alt charset capabilities
                // (xterm: ESC ( 0 and ESC ( B), is honored by switching the translation instead.
                if (ansiState == 1) {
                    ansiStart = i - 1;
                }
                if (c >= 0x30) {
                    ansiState = 0;
                    int escapeLength = i + 1 - ansiStart;
                    if (altIn != null && altOut != null) {
                        char[] alt = inAltCharset ? altOut : altIn;
                        if (alt.length == escapeLength
                                && ansi.regionMatches(ansiStart, String.valueOf(alt), 0, alt.length)) {
                            inAltCharset = !inAltCharset;
                            altMatched = 0;
                        } else if (alt.length > escapeLength
                                && ansi.regionMatches(ansiStart, String.valueOf(alt), 0, escapeLength)) {
                            // The sequence is only the start of a compound capability (the AT&T and
                            // Dasher terminfo entries use ESC ( 0 SO / ESC ( B SI): remember how much
                            // of it has been seen and match the rest against the characters that
                            // follow. The bytes stay out of the buffer, so an incomplete capability
                            // is dropped like any other sequence instead of reaching the terminal.
                            altMatched = escapeLength;
                        } else {
                            altMatched = 0;
                        }
                    }
                } else {
                    ansiState = 5;
                }
            } else {
                if (ansiState >= 1) {
                    // A terminal executes a C0 control (and ignores DEL) without leaving the escape
                    // sequence, so a lone ESC kept in front of one still turns a following ] [ P ...
                    // into OSC, CSI, DCS. A byte above 0x7E (other than the C1 introducers handled
                    // above) cannot continue a sequence either. The pending ESC (and intermediates)
                    // are dropped; the character itself is text.
                    ansiState = 0;
                    nonSgrSeen = false;
                }
                if (altMatched > 0) {
                    // A compound alt charset capability is partially matched: its remaining
                    // characters are part of the capability, not text.
                    char[] alt = inAltCharset ? altOut : altIn;
                    if (c == alt[altMatched]) {
                        if (++altMatched == alt.length) {
                            inAltCharset = !inAltCharset;
                            altMatched = 0;
                        }
                        continue;
                    }
                    altMatched = 0;
                }
                // Drop remaining C1 control characters (U+0080-U+009F) that reach
            // the text path. The string introducers (DCS, SOS, CSI, OSC, PM
            // and APC) are handled above and never reach this point, so this
            // covers the lone controls such as IND, NEL, HTS, RI, SS2, SS3,
            // SCI and ST.
            if (c >= 0x80 && c <= 0x9f) {
                // Drop it instead of appending it as text.
            } else if (c == '\t' && tabs.defined()) {
                    insertTab(current);
                } else {
                    ensureCapacity(length + 1);
                    if (inAltCharset) {
                        switch (c) {
                            case 'j':
                                c = '┘';
                                break;
                            case 'k':
                                c = '┐';
                                break;
                            case 'l':
                                c = '┌';
                                break;
                            case 'm':
                                c = '└';
                                break;
                            case 'n':
                                c = '┼';
                                break;
                            case 'q':
                                c = '─';
                                break;
                            case 't':
                                c = '├';
                                break;
                            case 'u':
                                c = '┤';
                                break;
                            case 'v':
                                c = '┴';
                                break;
                            case 'w':
                                c = '┬';
                                break;
                            case 'x':
                                c = '│';
                                break;
                        }
                    }
                    buffer[length] = c;
                    style[length] = this.current.getStyle();
                    if (c == '\n') {
                        lastLineLength = 0;
                    } else {
                        lastLineLength++;
                    }
                    length++;
                    if (altIn != null && altOut != null) {
                        char[] alt = inAltCharset ? altOut : altIn;
                        if (equals(buffer, length - alt.length, alt, 0, alt.length)) {
                            inAltCharset = !inAltCharset;
                            length -= alt.length;
                        }
                    }
                }
            }
        }
        return this;
    }

    private static boolean equals(char[] a, int aFromIndex, char[] b, int bFromIndex, int length) {
        if (aFromIndex < 0 || bFromIndex < 0 || aFromIndex + length > a.length || bFromIndex + length > b.length) {
            return false;
        }
        for (int i = 0; i < length; i++) {
            if (a[aFromIndex + i] != b[bFromIndex + i]) {
                return false;
            }
        }
        return true;
    }

    protected void insertTab(AttributedStyle s) {
        int nb = tabs.spaces(lastLineLength);
        ensureCapacity(length + nb);
        for (int i = 0; i < nb; i++) {
            buffer[length] = ' ';
            style[length] = s.getStyle();
            length++;
        }
        lastLineLength += nb;
    }

    /**
     * Sets the length of this attributed string builder.
     *
     * <p>
     * This method sets the length of this attributed string builder. If the
     * specified length is less than the current length, the builder is truncated;
     * if it is greater than the current length, the builder is extended with
     * undefined characters and styles.
     * </p>
     *
     * <p>
     * Note that extending the builder with this method may result in undefined
     * behavior if the extended region is accessed without first setting its
     * characters and styles.
     * </p>
     *
     * @param l the new length
     */
    public void setLength(int l) {
        if (l < length) {
            lastLineLength = 0;
            for (int i = l - 1; i >= 0 && buffer[i] != '\n'; i--) {
                lastLineLength++;
            }
        }
        length = l;
    }

    /**
     * Set the number of spaces a tab is expanded to. Tab size cannot be changed
     * after text has been added to prevent inconsistent indentation.
     *
     * If tab size is set to 0, tabs are not expanded (the default).
     * @param tabsize Spaces per tab or 0 for no tab expansion. Must be non-negative
     * @return this
     */
    public AttributedStringBuilder tabs(int tabsize) {
        if (tabsize < 0) {
            throw new IllegalArgumentException("Tab size must be non negative");
        }
        return tabs(Arrays.asList(tabsize));
    }

    /**
     * Sets the tab stops for this attributed string builder.
     *
     * <p>
     * This method sets the tab stops for this attributed string builder,
     * which are used for tab expansion when appending tab characters.
     * Tab stops cannot be changed after text has been added to prevent
     * inconsistent indentation.
     * </p>
     *
     * @param tabs the list of tab stop positions
     * @return this attributed string builder
     * @throws IllegalStateException if text has already been appended
     */
    public AttributedStringBuilder tabs(List<Integer> tabs) {
        if (length > 0) {
            throw new IllegalStateException("Cannot change tab size after appending text");
        }
        this.tabs = new TabStops(tabs);
        return this;
    }

    /**
     * Sets the alternate character set sequences for this builder.
     *
     * <p>
     * This method sets the alternate character set sequences for this builder,
     * which are used for handling special characters like box drawing characters.
     * The alternate character set cannot be changed after text has been added
     * to prevent inconsistent character rendering.
     * </p>
     *
     * @param altIn the sequence to enable the alternate character set, or null to disable
     * @param altOut the sequence to disable the alternate character set, or null to disable
     * @return this builder
     * @throws IllegalStateException if text has already been appended
     */
    public AttributedStringBuilder altCharset(String altIn, String altOut) {
        if (length > 0) {
            throw new IllegalStateException("Cannot change alternative charset after appending text");
        }
        this.altIn = altIn != null ? altIn.toCharArray() : null;
        this.altOut = altOut != null ? altOut.toCharArray() : null;
        return this;
    }

    /**
     * Applies the specified style to all matches of the pattern in this builder.
     *
     * <p>
     * This method finds all matches of the specified regular expression pattern in this
     * builder and applies the specified style to the matching regions. The style is
     * applied to all characters in each match.
     * </p>
     *
     * <p>Example usage:</p>
     * <pre>
     * builder.append("Error: File not found")
     *        .styleMatches(Pattern.compile("Error:"), AttributedStyle.DEFAULT.foreground(AttributedStyle.RED));
     * </pre>
     *
     * @param pattern the regular expression pattern to match
     * @param s the style to apply to matching regions
     * @return this builder
     */
    public AttributedStringBuilder styleMatches(Pattern pattern, AttributedStyle s) {
        Matcher matcher = SafeRegex.matcher(pattern, this);
        try {
            while (matcher.find()) {
                for (int i = matcher.start(); i < matcher.end(); i++) {
                    style[i] = (style[i] & ~s.getMask()) | s.getStyle();
                }
            }
        } catch (RegexTimeoutException e) {
            // Apply whatever matches we found so far
        }
        return this;
    }

    /**
     * Applies different styles to different capture groups in pattern matches.
     *
     * <p>
     * This method finds all matches of the specified regular expression pattern in this
     * builder and applies different styles to different capture groups in each match.
     * The first style in the list is applied to the first capture group, the second style
     * to the second capture group, and so on.
     * </p>
     *
     * <p>Example usage:</p>
     * <pre>
     * builder.append("Error: File not found")
     *        .styleMatches(Pattern.compile("(Error): (File not found)"),
     *                     Arrays.asList(
     *                         AttributedStyle.DEFAULT.foreground(AttributedStyle.RED),
     *                         AttributedStyle.DEFAULT.foreground(AttributedStyle.YELLOW)));
     * </pre>
     *
     * @param pattern the regular expression pattern to match
     * @param styles the list of styles to apply to capture groups
     * @return this builder
     * @throws IndexOutOfBoundsException if the pattern has fewer capture groups than styles
     */
    public AttributedStringBuilder styleMatches(Pattern pattern, List<AttributedStyle> styles) {
        Matcher matcher = SafeRegex.matcher(pattern, this);
        try {
            while (matcher.find()) {
                for (int group = 0; group < matcher.groupCount(); group++) {
                    AttributedStyle s = styles.get(group);
                    for (int i = matcher.start(group + 1); i < matcher.end(group + 1); i++) {
                        style[i] = (style[i] & ~s.getMask()) | s.getStyle();
                    }
                }
            }
        } catch (RegexTimeoutException e) {
            // Apply whatever matches we found so far
        }
        return this;
    }

    private static class TabStops {
        private List<Integer> tabs = new ArrayList<>();
        private int lastStop = 0;
        private int lastSize = 0;

        public TabStops(int tabs) {
            this.lastSize = tabs;
        }

        public TabStops(List<Integer> tabs) {
            this.tabs = tabs;
            int p = 0;
            for (int s : tabs) {
                if (s <= p) {
                    continue;
                }
                lastStop = s;
                lastSize = s - p;
                p = s;
            }
        }

        boolean defined() {
            return lastSize > 0;
        }

        int spaces(int lastLineLength) {
            int out = 0;
            if (lastLineLength >= lastStop) {
                out = lastSize - (lastLineLength - lastStop) % lastSize;
            } else {
                for (int s : tabs) {
                    if (s > lastLineLength) {
                        out = s - lastLineLength;
                        break;
                    }
                }
            }
            return out;
        }
    }
}
