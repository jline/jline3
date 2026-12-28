/*
 * Copyright (c) the original author(s).
 *
 * This software is distributable under the BSD license. See the terms of the
 * BSD license in the documentation provided with this software.
 *
 * https://opensource.org/licenses/BSD-3-Clause
 */
package org.jline.utils;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Collections;

import org.jline.terminal.impl.DumbTerminal;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AttributedStringTest {

    @Test
    void codePointMethodsRejectIndicesOutsideSubsequence() {
        AttributedString text = new AttributedString("before-middle-after").subSequence(7, 13);
        int length = text.length();

        assertThrows(IndexOutOfBoundsException.class, () -> text.codePointAt(-1));
        assertThrows(IndexOutOfBoundsException.class, () -> text.codePointAt(length));
        assertThrows(IndexOutOfBoundsException.class, () -> text.codePointBefore(0));
        assertThrows(IndexOutOfBoundsException.class, () -> text.codePointBefore(length + 1));
    }

    @Test
    void codePointMethodsRejectIndicesOutsideBuilderLength() {
        AttributedStringBuilder text = new AttributedStringBuilder().append("abc");
        int length = text.length();

        assertThrows(IndexOutOfBoundsException.class, () -> text.codePointAt(length));
        assertThrows(IndexOutOfBoundsException.class, () -> text.codePointBefore(length + 1));
    }

    @Test
    void codePointAtRespectsSubsequenceEnd() {
        AttributedString text = new AttributedString("x\uD834\uDD1Ey");
        AttributedString prefix = text.subSequence(1, 2);

        assertEquals(prefix.toString().codePointAt(0), prefix.codePointAt(0));
        assertEquals(text.toString().codePointAt(1), text.codePointAt(1));
    }

    @Test
    void codePointBeforeRespectsSubsequenceStart() {
        AttributedString text = new AttributedString("x\uD834\uDD1Ey");
        AttributedString suffix = text.subSequence(2, 3);

        assertEquals(suffix.toString().codePointBefore(1), suffix.codePointBefore(1));
        assertEquals(text.toString().codePointBefore(3), text.codePointBefore(3));
    }

    @Test
    void codePointAtRespectsTruncatedBuilderLength() {
        AttributedStringBuilder text = new AttributedStringBuilder().append("\uD834\uDD1E");
        text.setLength(1);

        assertEquals(text.toString().codePointAt(0), text.codePointAt(0));
    }

    @Test
    void test() {
        AttributedStringBuilder sb = new AttributedStringBuilder();
        sb.append("echo ");
        sb.append("foo", AttributedStyle.BOLD);

        assertEquals("echo \033[1mfoo\033[0m", sb.toAnsi());

        assertEquals("o f", sb.toString().substring(3, 6));
        assertEquals("o f", sb.columnSubSequence(3, 6).toString());
        assertEquals("o \033[1mf\033[0m", sb.columnSubSequence(3, 6).toAnsi());

        sb.append(" ");
        sb.style(AttributedStyle.DEFAULT.background(3));
        sb.append("blue");
        sb.style(AttributedStyle.DEFAULT.backgroundOff());
        sb.append(" ");

        assertEquals("echo \033[1mfoo\033[0m \033[43mblue\033[0m ", sb.toAnsi());

        sb.setLength(0);
        sb.append("echo ");
        sb.style(AttributedStyle.BOLD);
        sb.append("foo");
        sb.append(" ");
        sb.style(sb.style().background(3));
        sb.append("blue");
        sb.style(sb.style().backgroundOff());
        sb.append(" ");

        assertEquals("echo \033[1mfoo \033[43mblue\033[49m \033[0m", sb.toAnsi());

        sb.setLength(0);
        sb.style(AttributedStyle.DEFAULT);
        sb.append("plain");
        sb.style(sb.style().hidden());
        sb.append("\033[38;5;120m");
        sb.style(sb.style().hiddenOff());
        sb.append("green");
        sb.style(sb.style().hidden());
        sb.append("\033[39m");
        sb.style(sb.style().hiddenOff());
        sb.append("plain");
        assertEquals("plain\033[38;5;120mgreen\033[39mplain", sb.toAnsi());
        assertEquals("plaingreenplain".length(), sb.toAttributedString().columnLength());
    }

    @Test
    void testRuns() {
        String ansi = "echo \033[1mfoo\033[0m \033[43mblue\033[0m ";
        AttributedString sb = AttributedString.fromAnsi(ansi);

        assertEquals(0, sb.runStart(2));
        assertEquals(5, sb.runLimit(2));
        assertEquals(5, sb.runStart(5));
        assertEquals(8, sb.runLimit(6));
        assertEquals(8, sb.runStart(8));
        assertEquals(9, sb.runLimit(8));
        assertEquals(9, sb.runStart(9));
        assertEquals(13, sb.runLimit(9));
    }

    @Test
    void testAnsi() {
        String ansi = "echo \033[1mfoo \033[43mblue\033[0m ";
        AttributedString str = AttributedString.fromAnsi(ansi);
        assertEquals(ansi, str.toAnsi());
    }

    @Test
    void fromAnsiDropsOscInjection() {
        // A window-title OSC (ESC ] 0 ; ... BEL) embedded in otherwise plain text must not
        // survive into the rendered AttributedString. Otherwise showing an untrusted file or
        // log in the pager would let it drive the terminal (set the title, write the clipboard
        // via OSC 52, ...). The raw ESC also used to be counted as a visible column.
        AttributedString s = AttributedString.fromAnsi("\033]0;pwned\007OK");
        assertEquals("OK", s.toString());
        assertEquals("OK", s.toAnsi());
        assertEquals(2, s.columnLength());
    }

    @Test
    void fromAnsiDropsLoneEscBeforeControlCharacter() {
        // A terminal stays in the escape sequence across a second ESC, a C0 control (other than
        // CAN/SUB) or DEL, so ESC ESC ] ..., ESC BEL ] ... and ESC DEL ] ... still reach it as OSC.
        // Passing the first ESC through raw would bypass the string-sequence stripping above.
        AttributedString s = AttributedString.fromAnsi("A\033\033]52;c;cHduZWQ=\007B");
        assertEquals("AB", s.toString());
        assertEquals("AB", s.toAnsi());
        assertEquals("AB", AttributedString.stripAnsi("A\033\033]0;pwned\007B"));
        assertEquals("AB", AttributedString.stripAnsi("A\033\033Pq\033\\B"));
        assertEquals("AB", AttributedString.stripAnsi("A\033\033[2JB"));
        assertEquals(
                "\033[31mred\033[0m",
                AttributedString.fromAnsi("\033\033[31mred\033[0m").toAnsi());
        // The ESC is dropped; what follows the control character is plain text
        assertEquals(
                "A\007]0;pwned\007B",
                AttributedString.fromAnsi("A\033\007]0;pwned\007B").toAnsi());
        assertEquals(
                "A\r]0;pwned\007B",
                AttributedString.fromAnsi("A\033\r]0;pwned\007B").toAnsi());
        assertEquals(
                "A\u007f]0;pwned\007B",
                AttributedString.fromAnsi("A\033\u007f]0;pwned\007B").toAnsi());
    }

    @Test
    void stripAnsiRemovesStringSequences() {
        // OSC terminated by BEL
        assertEquals("hello", AttributedString.stripAnsi("\033]0;title\007hello"));
        // OSC 52 (clipboard) terminated by ST (ESC \)
        assertEquals("AB", AttributedString.stripAnsi("A\033]52;c;ZXZpbA==\033\\B"));
        // DCS terminated by ST
        assertEquals("xy", AttributedString.stripAnsi("x\033P1;2q\033\\y"));
        // APC terminated by ST
        assertEquals("z", AttributedString.stripAnsi("\033_payload\033\\z"));
        // SOS terminated by ST
        assertEquals("ab", AttributedString.stripAnsi("a\033Xpayload\033\\b"));
        // PM terminated by ST
        assertEquals("cd", AttributedString.stripAnsi("c\033^payload\033\\d"));
    }

    @Test
    void stripAnsiConsumesUnterminatedStringSequence() {
        // A string sequence with no BEL or ST terminator is consumed to the end of the
        // input; the payload must not leak into the visible text.
        assertEquals("pre", AttributedString.stripAnsi("pre\033]0;payload"));
        assertEquals("pre", AttributedString.stripAnsi("pre\033Ppayload"));
        // Trailing ESC inside the string (start of a potential ST) must not leak either
        assertEquals("pre", AttributedString.stripAnsi("pre\033]0;payload\033"));
    }

    @Test
    void fromAnsiDropsEscapeSequencesWithoutCsi() {
        // ECMA-35 escape sequences that are neither CSI nor a string: ESC and a single final
        // byte (ESC c resets the terminal, ESC Z asks it to identify itself on stdin, ESC 7 and
        // ESC 8 save and restore the cursor, ESC = switches the keypad mode) or ESC, one or more
        // intermediate bytes 0x20-0x2F and a final byte (ESC # 8 fills the screen with E, ESC ( 0
        // designates the line drawing set). A terminal executes them like CSI and OSC, so they
        // must not survive the stripping either. The ESC also used to count as a visible column.
        AttributedString s = AttributedString.fromAnsi("A\033cB");
        assertEquals("AB", s.toString());
        assertEquals("AB", s.toAnsi());
        assertEquals(2, s.columnLength());
        assertEquals("AB", AttributedString.stripAnsi("A\033ZB"));
        assertEquals("AB", AttributedString.stripAnsi("A\033=B"));
        assertEquals("AB", AttributedString.stripAnsi("A\u001b7B\u001b8"));
        assertEquals("AB", AttributedString.stripAnsi("A\033#8B"));
        assertEquals("AB", AttributedString.stripAnsi("A\033(0B"));
        assertEquals("AB", AttributedString.stripAnsi("A\033%/GB"));
        // ESC k ... ESC \ renames the window under GNU screen and tmux: the two sequences are
        // dropped, the title bytes are plain text
        assertEquals("ApwnedB", AttributedString.stripAnsi("A\033kpwned\033\\B"));
        // SGR styling after a dropped sequence is unaffected
        assertEquals(
                "\033[31mred\033[0m",
                AttributedString.fromAnsi("\033c\033[31mred\033[0m").toAnsi());
        // ESC followed by a byte outside 0x20-0x7E is not a sequence: the ESC is dropped and the
        // character is text, as for a control character
        assertEquals("AéB", AttributedString.fromAnsi("A\033éB").toAnsi());
        assertEquals("AéB", AttributedString.stripAnsi("A\033(éB"));
        // trailing incomplete sequence
        assertEquals("A", AttributedString.stripAnsi("A\033("));
    }

    @Test
    void fromAnsiRestartsSequenceAfterIntermediateBytes() {
        // ESC, a 7-bit or 8-bit CSI, or an 8-bit C1 string introducer arriving after ESC and
        // intermediate bytes restarts parsing, as on a terminal: the OSC 52 payload (clipboard
        // write) and the CSI must not be let through as text because an incomplete sequence
        // precedes them.
        assertEquals("AB", AttributedString.stripAnsi("A\033(\033]52;c;cHduZWQ=\007B"));
        assertEquals("AB", AttributedString.stripAnsi("A\033(\u009d52;c;cHduZWQ=\007B"));
        assertEquals("AB", AttributedString.stripAnsi("A\033(\u0090payload\u009cB"));
        assertEquals("AB", AttributedString.stripAnsi("A\033#\u009b2JB"));
        assertEquals("AB", AttributedString.stripAnsi("A\033#\033[2JB"));
        // the SGR of the restarted sequence applies
        assertEquals(
                "A\033[31mB\033[0m",
                AttributedString.fromAnsi("A\033(\033[31mB").toAnsi());
    }

    @Test
    void fromAnsiTogglesAltCharsetWithEscapeSequence() {
        // When the terminal's enter/exit alt charset capabilities are escape sequences (xterm:
        // ESC ( 0 and ESC ( B) they are consumed and still switch the line drawing translation.
        AttributedString s = AttributedString.fromAnsi(
                "\033(0lqk\033(Bx\033(0mqj", Collections.singletonList(0), "\033(0", "\033(B");
        assertEquals("┌─┐x└─┘", s.toString());
        assertEquals(7, s.columnLength());
        // Shift Out / Shift In (screen: ^N and ^O) keep working as well
        AttributedString t = AttributedString.fromAnsi("\016lqk\017x", Collections.singletonList(0), "\016", "\017");
        assertEquals("┌─┐x", t.toString());
        // the exit sequence is only recognised while in the alternate charset, the entry
        // sequence only outside of it
        AttributedString u = AttributedString.fromAnsi("\033(Blqk", Collections.singletonList(0), "\033(0", "\033(B");
        assertEquals("lqk", u.toString());
        // A compound capability (an escape sequence followed by SO/SI, as in the AT&T and Dasher
        // terminfo entries) is matched across the sequence and the characters after it
        AttributedString v =
                AttributedString.fromAnsi("\033(0\016lqk\017x", Collections.singletonList(0), "\033(0\016", "\017");
        assertEquals("┌─┐x", v.toString());
        assertEquals(4, v.columnLength());
        AttributedString w = AttributedString.fromAnsi(
                "\033(0\016lqk\033(B\017x", Collections.singletonList(0), "\033(0\016", "\033(B\017");
        assertEquals("┌─┐x", w.toString());
        // A compound capability that never completes leaves nothing behind: its bytes stay
        // dropped like any other escape sequence instead of surfacing as text
        assertEquals(
                "x",
                AttributedString.fromAnsi("\033(0x", Collections.singletonList(0), "\033(0\016", "\017")
                        .toString());
        assertEquals(
                "",
                AttributedString.fromAnsi("\033(0", Collections.singletonList(0), "\033(0\016", "\017")
                        .toString());
        // An intervening CSI sequence between the escape prefix and the continuation must
        // clear the partial match — the capability bytes were not contiguous and
        // translation must not activate
        assertEquals(
                "xlqk",
                AttributedString.fromAnsi("\033(0\033[31mxlqk", Collections.singletonList(0), "\033(0x", "\017")
                        .toString());
    }

    @Test
    void fromAnsiKeepsSgrWhileDroppingOsc() {
        // Dropping the OSC prefix must not disturb the SGR color styling that follows it.
        AttributedString s = AttributedString.fromAnsi("\033]0;t\007\033[31mred\033[0m");
        assertEquals("red", s.toString());
        assertEquals("\033[31mred\033[0m", s.toAnsi());
    }

    @Test
    void fromAnsiDropsEightBitControlSequences() {
        // ECMA-48 defines single-character 8-bit forms of the introducers: CSI is U+009B,
        // OSC U+009D, DCS U+0090, SOS U+0098, PM U+009E, APC U+009F, and ST is U+009C.
        // Terminals that parse decoded code points (VTE) execute them exactly like the
        // ESC-introduced forms, so they must be dropped the same way.
        AttributedString s = AttributedString.fromAnsi("A\u009d52;c;cHduZWQ=\u009cB");
        assertEquals("AB", s.toString());
        assertEquals("AB", s.toAnsi());
        assertEquals(2, s.columnLength());
        // 8-bit OSC terminated by BEL
        assertEquals("xy", AttributedString.stripAnsi("x\u009d0;title\u0007y"));
        // 8-bit DCS, SOS, PM and APC terminated by 8-bit ST
        assertEquals("ab", AttributedString.stripAnsi("a\u0090payload\u009cb"));
        assertEquals("cd", AttributedString.stripAnsi("c\u0098payload\u009cd"));
        assertEquals("ef", AttributedString.stripAnsi("e\u009epayload\u009cf"));
        assertEquals("gh", AttributedString.stripAnsi("g\u009fpayload\u009ch"));
        // BEL must NOT terminate DCS, SOS, PM or APC (only OSC); BEL mid-payload is treated
        // as payload and the string continues until the actual ST terminator.
        assertEquals("AB", AttributedString.stripAnsi("A\u0090dcs\u0007payload\u009cB"));
        assertEquals("AB", AttributedString.stripAnsi("A\u0098sos\u0007payload\u009cB"));
        assertEquals("AB", AttributedString.stripAnsi("A\u009epm\u0007payload\u009cB"));
        assertEquals("AB", AttributedString.stripAnsi("A\u009fapc\u0007payload\u009cB"));
        assertEquals("AB", AttributedString.stripAnsi("A\033Pdcs\007payload\033\\B"));
        assertEquals("AB", AttributedString.stripAnsi("A\033Xsos\007payload\033\\B"));
        assertEquals("AB", AttributedString.stripAnsi("A\033^pm\007payload\033\\B"));
        assertEquals("AB", AttributedString.stripAnsi("A\033_apc\007payload\033\\B"));
        // 7-bit introducer closed by 8-bit ST, and the reverse
        assertEquals("ij", AttributedString.stripAnsi("i\033]0;t\u009cj"));
        assertEquals("kl", AttributedString.stripAnsi("k\u009d0;t\033\\l"));
        // unterminated 8-bit string sequence is consumed to the end of the input
        assertEquals("pre", AttributedString.stripAnsi("pre\u009d0;payload"));
        // 8-bit CSI: non-SGR is dropped, SGR still styles the text
        assertEquals("pq", AttributedString.stripAnsi("p\u009b2Jq"));
        AttributedString sgr = AttributedString.fromAnsi("\u009b31mred\u009b0m");
        assertEquals("red", sgr.toString());
        assertEquals("\033[31mred\033[0m", sgr.toAnsi());
        // private-mode CSI (e.g. ESC [ ? 25 l — cursor hide): the '?' parameter byte must not
        // reset the CSI parser prematurely, causing the remainder to leak into visible text
        assertEquals("ab", AttributedString.stripAnsi("a\033[?25lb"));
        assertEquals("cd", AttributedString.stripAnsi("c\033[?1049hd"));
        // private-mode CSI with 'm' as the final byte (e.g. ESC [ > 4 m — xterm XTMODKEYS):
        // must not pass the private-parameter bytes to Integer.parseInt (NumberFormatException)
        assertEquals("ef", AttributedString.stripAnsi("e\033[>4mf"));
        assertEquals("gh", AttributedString.stripAnsi("g\033[>4;2mh"));
        // 8-bit CSI (U+009B) after a pending ESC: both bytes consumed together
        assertEquals("ij", AttributedString.stripAnsi("i\033\u009b?25lj"));
        // ESC followed by an 8-bit C1 string introducer: both bytes must be consumed together
        // (the pending ESC is not emitted, and the sequence is dropped normally)
        assertEquals("mn", AttributedString.stripAnsi("m\033\u009d0;title\007n"));
        assertEquals("op", AttributedString.stripAnsi("o\033\u009d0;payload\u009cp"));
        // ESC interrupting a CSI sequence aborts the CSI and starts a new escape sequence
        assertEquals("ab", AttributedString.stripAnsi("a\033[?25\033[31mb"));
        // Out-of-range SGR parameters must not throw NumberFormatException
        assertEquals("ab", AttributedString.stripAnsi("a\033[2147483648mb"));
        assertEquals("ab", AttributedString.stripAnsi("a\033[38;2;2147483648;0;0mb"));
        // Malformed RGB color group: the g and b components (here "1" and "2") must be
        // consumed as part of the color group, not leaked as standalone SGR parameters.
        // A stripAnsi text assertion alone does not verify styling — a style check is required.
        // With the old "ignore" catch, "1" (bold) and "2" (faint) would leak as standalone
        // params; the new catch advances j past the full color group, leaving style at DEFAULT.
        AttributedString malformedRgb = AttributedString.fromAnsi("\033[38;2;2147483648;1;2mtext");
        assertEquals("text", malformedRgb.toString());
        // "1" and "2" must not have applied bold+faint — style must be default
        assertEquals(AttributedStyle.DEFAULT, malformedRgb.styleAt(0));
        // Malformed extended-color mode byte (empty string between semicolons, e.g. "38;;1m"):
        // must not cause an infinite loop when the mode byte itself fails parseInt.
        // The previous j = jBefore reset caused the while loop to retry "38" indefinitely.
        assertEquals("X", AttributedString.fromAnsi("\033[31m\033[38;;1mX").toString());
        assertEquals("X", AttributedString.stripAnsi("\033[31m\033[38;;1mX"));
        // Incomplete RGB group: fewer than 3 components after "38;2" (e.g. ESC[38;2;1;2m).
        // The remaining components must be consumed and not misinterpreted as standalone SGR
        // parameters (SGR 1 = bold, SGR 2 = faint). Style at the character must be DEFAULT.
        AttributedString incompleteRgb = AttributedString.fromAnsi("\033[38;2;1;2mX");
        assertEquals("X", incompleteRgb.toString());
        assertEquals(AttributedStyle.DEFAULT, incompleteRgb.styleAt(0));
        // 8-bit string introducer (e.g. U+009D OSC) arriving while in CSI state (ansiState==2)
        // must abort the CSI and enter the string-discard state; the full payload through the
        // terminator must be dropped, and text after the terminator must survive unmodified.
        assertEquals("ab", AttributedString.stripAnsi("a\033[?\u009d0;title\007b"));
        assertEquals("ab", AttributedString.stripAnsi("a\033[?\u009d0;payload\u009cb"));
        // ESC inside a string sequence (state 4): only ESC \ is ST — other introducers must
        // keep discarding; a non-introducer non-backslash byte returns to string-discard state.
        // ESC \ terminates: text after ST survives
        assertEquals("ab", AttributedString.stripAnsi("a\033]0;title\033\\b"));
        // ESC + string-introducer (e.g. ESC ]) restarts string-discard: payload still dropped
        assertEquals("b", AttributedString.stripAnsi("\033]outer\033]inner\007b"));
        // ESC + non-introducer non-backslash: return to string-discard, not terminate
        assertEquals("b", AttributedString.stripAnsi("\033]title\033xstill-payload\007b"));
        // ESC before BEL or 8-bit ST (U+009C) inside string sequence: must terminate (state 4 -> 0)
        assertEquals("ab", AttributedString.stripAnsi("a\033]title\033\007b"));
        assertEquals("ab", AttributedString.stripAnsi("a\033]title\033\u009cb"));
        // Security: ESC [ inside an OSC/DCS string payload is payload data per ECMA-48 §5.6,
        // NOT a CSI introducer. Treating it as CSI would let injected SGR/CSI commands escape
        // the string boundary and reach the terminal. The full sequence up to BEL must be dropped.
        assertEquals("end", AttributedString.stripAnsi("\033]title\033[31mred\007end"));
        assertEquals("end", AttributedString.stripAnsi("\033]title\033\u009b?25lend\007end"));
    // Remaining lone C1 controls (IND, NEL, HTS, RI, SS2, SS3, SCI and ST) are
        // not introducers, but a terminal still executes them, so they must not
        // survive as text or count as visible columns either.
        AttributedString lone =
                AttributedString.fromAnsi("A\u0084B\u0085C\u0088D\u008dE\u008eF\u008fG\u009aH\u009cI");
        assertEquals("ABCDEFGHI", lone.toString());
        assertEquals("ABCDEFGHI", lone.toAnsi());
        assertEquals(9, lone.columnLength());
        assertEquals(
                "ABCDEFGHI",
                AttributedString.stripAnsi("A\u0084B\u0085C\u0088D\u008dE\u008eF\u008fG\u009aH\u009cI"));
        for (int c = 0x80; c <= 0x9f; c++) {
            if (c == 0x90 || c == 0x98 || c == 0x9b || c == 0x9d || c == 0x9e || c == 0x9f) {
                continue;
            }
            assertEquals("AB", AttributedString.stripAnsi("A" + (char) c + "B"));
        }
    }

    @Test
    void testBoldThenFaint() {
        AttributedStringBuilder sb = new AttributedStringBuilder();
        sb.styled(AttributedStyle::bold, "bold ");
        sb.styled(AttributedStyle::faint, "faint");
        assertEquals("\u001b[1mbold \u001b[22;2mfaint\u001b[0m", sb.toAnsi());
    }

    @Test
    void testBoldAndFaint() {
        AttributedStringBuilder sb = new AttributedStringBuilder();
        sb.styled(AttributedStyle::bold, s -> s.append("bold ").styled(AttributedStyle::faint, "faint"));
        assertEquals("\u001b[1mbold \u001b[2mfaint\u001b[0m", sb.toAnsi());
    }

    @Test
    void test256Colors() throws IOException {
        AttributedStringBuilder sb = new AttributedStringBuilder();
        sb.style(sb.style().background(254));
        sb.append("Hello");
        assertEquals(
                "\033[48;5;254mHello\033[0m",
                sb.toAnsi(new DumbTerminal(
                        "dumb",
                        "xterm-256color",
                        new ByteArrayInputStream(new byte[0]),
                        new ByteArrayOutputStream(),
                        null)));
    }

    @Test
    void testCharWidth() {
        AttributedStringBuilder sb = new AttributedStringBuilder();
        sb.append("\u2329\u2329\u2329\u2329"); // 〈〈〈
        assertEquals(4, sb.length());
        assertEquals(8, sb.columnLength());

        assertEquals("", sb.columnSubSequence(0, 1).toString());
        assertEquals("\u2329", sb.columnSubSequence(1, 3).toString());
        assertEquals("\u2329\u2329\u2329", sb.columnSubSequence(3, 8).toString());
    }

    @Test
    void testColors() {
        String ansiStr = new AttributedStringBuilder()
                .append("This i")
                .style(AttributedStyle.DEFAULT.foreground(AttributedStyle.BLUE))
                .append("s")
                .style(AttributedStyle.DEFAULT.foreground(AttributedStyle.YELLOW))
                .append(" a")
                .style(AttributedStyle.DEFAULT.foreground(AttributedStyle.RED))
                .append(" Test.")
                .toAnsi();
        assertEquals("This i\u001B[34ms\u001B[33m a\u001B[31m Test.\u001B[0m", ansiStr);
    }

    @Test
    void testColumns() {
        AttributedString message = new AttributedString("👍");
        int messageLength = message.columnLength();
        assertEquals(2, messageLength);
        AttributedString messageAgain = message.columnSubSequence(0, messageLength);
        assertEquals("👍", messageAgain.toString());

        message = new AttributedString("\uD83D\uDC46" + "\uD83D\uDC46\uD83C\uDFFB"
                + "\uD83D\uDC46\uD83C\uDFFC"
                + "\uD83D\uDC46\uD83C\uDFFD"
                + "\uD83D\uDC46\uD83C\uDFFE"
                + "\uD83D\uDC46\uD83C\uDFFF");
        messageLength = message.columnLength();
        assertEquals(12, messageLength);
    }

    /**
     * BMP characters with Emoji_Presentation=Yes should have column width 2.
     * These are legacy Unicode characters (Dingbats, Miscellaneous Symbols, etc.)
     * that modern terminals render as 2 columns wide.
     * See https://github.com/jline/jline3/issues/1648
     */
    @Test
    void testBmpEmojiWidth() {
        // SMP emoji (0x1F000+) — already handled
        assertEquals(2, new AttributedString("\uD83D\uDE00").columnLength()); // 😀 U+1F600
        assertEquals(2, new AttributedString("\uD83D\uDD34").columnLength()); // 🔴 U+1F534

        // BMP Emoji_Presentation=Yes — Miscellaneous Technical
        assertEquals(2, new AttributedString("\u231A").columnLength()); // ⌚ U+231A
        assertEquals(2, new AttributedString("\u231B").columnLength()); // ⌛ U+231B
        assertEquals(2, new AttributedString("\u23E9").columnLength()); // ⏩ U+23E9
        assertEquals(2, new AttributedString("\u23F0").columnLength()); // ⏰ U+23F0
        assertEquals(2, new AttributedString("\u23F3").columnLength()); // ⏳ U+23F3

        // BMP Emoji_Presentation=Yes — Miscellaneous Symbols
        assertEquals(2, new AttributedString("\u2614").columnLength()); // ☔ U+2614
        assertEquals(2, new AttributedString("\u2615").columnLength()); // ☕ U+2615
        assertEquals(2, new AttributedString("\u267F").columnLength()); // ♿ U+267F
        assertEquals(2, new AttributedString("\u2693").columnLength()); // ⚓ U+2693
        assertEquals(2, new AttributedString("\u26A1").columnLength()); // ⚡ U+26A1
        assertEquals(2, new AttributedString("\u26BD").columnLength()); // ⚽ U+26BD
        assertEquals(2, new AttributedString("\u26D4").columnLength()); // ⛔ U+26D4
        assertEquals(2, new AttributedString("\u26FD").columnLength()); // ⛽ U+26FD

        // BMP Emoji_Presentation=Yes — Dingbats
        assertEquals(2, new AttributedString("\u2705").columnLength()); // ✅ U+2705
        assertEquals(2, new AttributedString("\u270A").columnLength()); // ✊ U+270A
        assertEquals(2, new AttributedString("\u2728").columnLength()); // ✨ U+2728
        assertEquals(2, new AttributedString("\u274C").columnLength()); // ❌ U+274C
        assertEquals(2, new AttributedString("\u274E").columnLength()); // ❎ U+274E
        assertEquals(2, new AttributedString("\u2753").columnLength()); // ❓ U+2753
        assertEquals(2, new AttributedString("\u2757").columnLength()); // ❗ U+2757
        assertEquals(2, new AttributedString("\u2795").columnLength()); // ➕ U+2795

        // BMP Emoji_Presentation=Yes — Miscellaneous Symbols and Arrows
        assertEquals(2, new AttributedString("\u2B1B").columnLength()); // ⬛ U+2B1B
        assertEquals(2, new AttributedString("\u2B50").columnLength()); // ⭐ U+2B50
        assertEquals(2, new AttributedString("\u2B55").columnLength()); // ⭕ U+2B55

        // Non-emoji neighbors should remain width 1
        assertEquals(1, new AttributedString("\u2713").columnLength()); // ✓ U+2713
        assertEquals(1, new AttributedString("\u2717").columnLength()); // ✗ U+2717
        assertEquals(1, new AttributedString("\u274B").columnLength()); // ❋ U+274B
        assertEquals(1, new AttributedString("\u2756").columnLength()); // ❖ U+2756

        // Zodiac signs (Emoji_Presentation=Yes)
        assertEquals(2, new AttributedString("\u2648").columnLength()); // ♈ U+2648
        assertEquals(2, new AttributedString("\u2653").columnLength()); // ♓ U+2653

        // Multiple BMP emoji in one string
        assertEquals(4, new AttributedString("\u2705\u274C").columnLength()); // ✅❌
    }

    /**
     * Test updated combining (zero-width) table covers Unicode 16.0 characters.
     * The old table (from ~Unicode 5.1) missed many newer combining marks.
     */
    @Test
    void testUnicode16Combining() {
        // Vedic Extensions (U+1CD0-1CF9) — added in Unicode 5.2+
        assertEquals(0, WCWidth.wcwidth(0x1CD0)); // VEDIC TONE KARSHANA
        assertEquals(0, WCWidth.wcwidth(0x1CF4)); // VEDIC TONE CANDRA ABOVE

        // Combining Diacritical Marks Extended (U+1AB0-1ACE) — added in Unicode 7.0+
        assertEquals(0, WCWidth.wcwidth(0x1AB0)); // COMBINING DOUBLED CIRCUMFLEX ACCENT
        assertEquals(0, WCWidth.wcwidth(0x1ACE)); // last in block

        // Myanmar Extended combining marks
        assertEquals(0, WCWidth.wcwidth(0x103D)); // MYANMAR CONSONANT SIGN MEDIAL WA
        assertEquals(0, WCWidth.wcwidth(0x103E)); // MYANMAR CONSONANT SIGN MEDIAL HA
        assertEquals(0, WCWidth.wcwidth(0x105E)); // MYANMAR CONSONANT SIGN MON MEDIAL NA

        // Combining Diacritical Marks Supplement extended range (U+20D0-20F0)
        assertEquals(0, WCWidth.wcwidth(0x20F0)); // COMBINING ASTERISK ABOVE

        // Cyrillic Extended-A combining (U+2DE0-2DFF) — added in Unicode 5.1
        assertEquals(0, WCWidth.wcwidth(0x2DE0)); // COMBINING CYRILLIC LETTER BE

        // Mongolian Free Variation Selectors (U+180E-180F) — was missing 180E-180F
        assertEquals(0, WCWidth.wcwidth(0x180E)); // MONGOLIAN VOWEL SEPARATOR
        assertEquals(0, WCWidth.wcwidth(0x180F)); // MONGOLIAN FREE VARIATION SELECTOR FOUR

        // SMP combining marks from newer scripts
        assertEquals(0, WCWidth.wcwidth(0x10AE5)); // MANICHAEAN ABBREVIATION MARK ABOVE
        assertEquals(0, WCWidth.wcwidth(0x11038)); // BRAHMI VOWEL SIGN AA
        assertEquals(0, WCWidth.wcwidth(0x1CF00)); // ZNAMENNY COMBINING MARK

        // Bidi/Format characters added after Unicode 5.1
        assertEquals(0, WCWidth.wcwidth(0x2066)); // LEFT-TO-RIGHT ISOLATE
        assertEquals(0, WCWidth.wcwidth(0x2069)); // POP DIRECTIONAL ISOLATE

        // Non-combining neighbors should still be width 1
        assertEquals(1, WCWidth.wcwidth(0x1ACF)); // after combining block
        assertEquals(1, WCWidth.wcwidth(0x0904)); // DEVANAGARI LETTER SHORT A (Lo, not Mn/Me/Cf)
    }

    /**
     * Test updated East Asian Width table covers Unicode 16.0 ranges.
     * The old code missed Hangul Jamo Extended-A, Tangut, Kana extensions, etc.
     */
    @Test
    void testUnicode16EastAsianWidth() {
        // Hangul Jamo Extended-A (U+A960-A97C) — was missing
        assertEquals(2, WCWidth.wcwidth(0xA960)); // HANGUL CHOSEONG TIKEUT-MIEUM
        assertEquals(2, WCWidth.wcwidth(0xA97C)); // HANGUL CHOSEONG SSANGYEORINHIEUH

        // Tangut (U+17000-187F7) — was missing
        assertEquals(2, WCWidth.wcwidth(0x17000)); // TANGUT IDEOGRAPH
        assertEquals(2, WCWidth.wcwidth(0x187F7)); // last Tangut ideograph

        // Tangut Components (U+18800-18CD5) — was missing
        assertEquals(2, WCWidth.wcwidth(0x18800)); // TANGUT COMPONENT

        // Kana Supplement (U+1B000-1B122) — was missing
        assertEquals(2, WCWidth.wcwidth(0x1B000)); // KATAKANA LETTER ARCHAIC E
        assertEquals(2, WCWidth.wcwidth(0x1B122)); // KATAKANA LETTER ARCHAIC WU

        // Nushu (U+1B170-1B2FB) — was missing
        assertEquals(2, WCWidth.wcwidth(0x1B170)); // NUSHU CHARACTER

        // Tai Xuan Jing Symbols (U+1D300-1D356) — was missing
        assertEquals(2, WCWidth.wcwidth(0x1D300)); // MONOGRAM FOR EARTH

        // Trigrams (U+2630-2637) — was missing
        assertEquals(2, WCWidth.wcwidth(0x2630)); // TRIGRAM FOR HEAVEN ☰
        assertEquals(2, WCWidth.wcwidth(0x2637)); // TRIGRAM FOR EARTH ☷

        // Yijing mono/digrams (U+268A-268F) — was missing
        assertEquals(2, WCWidth.wcwidth(0x268A)); // MONOGRAM FOR YANG

        // SMP emoji — more precise ranges than old 0x1F000-0x1FEEE
        assertEquals(2, WCWidth.wcwidth(0x1F600)); // 😀
        assertEquals(2, WCWidth.wcwidth(0x1F4A9)); // 💩
        assertEquals(2, WCWidth.wcwidth(0x1FAF8)); // 🫸 (last emoji in Unicode 16.0)

        // CJK basics still work
        assertEquals(2, WCWidth.wcwidth(0x4E00)); // 一
        assertEquals(2, WCWidth.wcwidth(0xAC00)); // 가 (Hangul)
        assertEquals(2, WCWidth.wcwidth(0x3041)); // ぁ (Hiragana)
        assertEquals(2, WCWidth.wcwidth(0xFF01)); // ！ (Fullwidth)

        // Extension B..F and G..J
        assertEquals(2, WCWidth.wcwidth(0x20000)); // CJK Extension B
        assertEquals(2, WCWidth.wcwidth(0x30000)); // CJK Extension G

        // Non-wide characters should still be 1
        assertEquals(1, WCWidth.wcwidth(0x0041)); // A
        assertEquals(1, WCWidth.wcwidth(0x00E9)); // é
    }
}
