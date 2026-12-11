/*
 * Copyright (c) the original author(s).
 *
 * This software is distributable under the BSD license. See the terms of the
 * BSD license in the documentation provided with this software.
 *
 * https://opensource.org/licenses/BSD-3-Clause
 */
package org.jline.terminal.impl;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Optional;

import org.jline.terminal.Terminal;
import org.jline.terminal.TerminalBuilder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for the terminal graphics functionality.
 */
class TerminalGraphicsTest {

    /** A name that closes the enclosing sequence, then follows it with an OSC that sets the window title. */
    private static final String ESCAPING_NAME = "photo\033\\\033]0;pwned\007";

    private BufferedImage testImage;

    @BeforeEach
    void setUp() {
        // Create a simple test image
        testImage = new BufferedImage(100, 100, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = testImage.createGraphics();
        g.setColor(Color.RED);
        g.fillRect(0, 0, 50, 50);
        g.setColor(Color.BLUE);
        g.fillRect(50, 0, 50, 50);
        g.setColor(Color.GREEN);
        g.fillRect(0, 50, 50, 50);
        g.setColor(Color.YELLOW);
        g.fillRect(50, 50, 50, 50);
        g.dispose();
    }

    @Test
    void testAvailableProtocols() {
        List<TerminalGraphics> protocols = TerminalGraphicsManager.getAvailableProtocols();

        assertNotNull(protocols);
        // Check for at least 3 protocols (Kitty, iTerm2, Sixel)
        // ServiceLoader may load additional implementations
        assertTrue(protocols.size() >= 3, "Expected at least 3 protocols, but found " + protocols.size());

        // Check that all expected protocols are present
        boolean hasKitty = protocols.stream().anyMatch(p -> p.getProtocol() == TerminalGraphics.Protocol.KITTY);
        boolean hasITerm2 = protocols.stream().anyMatch(p -> p.getProtocol() == TerminalGraphics.Protocol.ITERM2);
        boolean hasSixel = protocols.stream().anyMatch(p -> p.getProtocol() == TerminalGraphics.Protocol.SIXEL);

        assertTrue(hasKitty, "Kitty protocol should be available");
        assertTrue(hasITerm2, "iTerm2 protocol should be available");
        assertTrue(hasSixel, "Sixel protocol should be available");
    }

    @Test
    void testProtocolPriorities() {
        List<TerminalGraphics> protocols = TerminalGraphicsManager.getAvailableProtocols();

        // Find each protocol
        TerminalGraphics kitty = protocols.stream()
                .filter(p -> p.getProtocol() == TerminalGraphics.Protocol.KITTY)
                .findFirst()
                .orElse(null);
        TerminalGraphics iterm2 = protocols.stream()
                .filter(p -> p.getProtocol() == TerminalGraphics.Protocol.ITERM2)
                .findFirst()
                .orElse(null);
        TerminalGraphics sixel = protocols.stream()
                .filter(p -> p.getProtocol() == TerminalGraphics.Protocol.SIXEL)
                .findFirst()
                .orElse(null);

        assertNotNull(kitty);
        assertNotNull(iterm2);
        assertNotNull(sixel);

        // Check priority ordering: Kitty > iTerm2 > Sixel
        assertTrue(kitty.getPriority() > iterm2.getPriority(), "Kitty should have higher priority than iTerm2");
        assertTrue(iterm2.getPriority() > sixel.getPriority(), "iTerm2 should have higher priority than Sixel");
    }

    @Test
    void testImageConversion() throws IOException {
        // Test each protocol's image conversion
        KittyGraphics kitty = new KittyGraphics();
        ITerm2Graphics iterm2 = new ITerm2Graphics();
        SixelGraphics sixel = new SixelGraphics();

        TerminalGraphics.ImageOptions options = new TerminalGraphics.ImageOptions();

        // Test basic conversion
        String kittyResult = kitty.convertImage(testImage, options);
        String iterm2Result = iterm2.convertImage(testImage, options);
        String sixelResult = sixel.convertImage(testImage, options);

        assertNotNull(kittyResult);
        assertNotNull(iterm2Result);
        assertNotNull(sixelResult);

        // Check that each protocol produces the expected format
        assertTrue(kittyResult.startsWith("\033_G"), "Kitty output should start with Kitty escape sequence");
        assertTrue(kittyResult.endsWith("\033\\"), "Kitty output should end with Kitty terminator");

        assertTrue(
                iterm2Result.startsWith("\033]1337;File="), "iTerm2 output should start with iTerm2 escape sequence");
        assertTrue(iterm2Result.endsWith("\007"), "iTerm2 output should end with BEL");

        assertTrue(sixelResult.contains("#"), "Sixel output should contain color definitions");
    }

    @Test
    void testImageOptions() throws IOException {
        SixelGraphics sixel = new SixelGraphics();

        // Test with width and height options
        TerminalGraphics.ImageOptions options =
                new TerminalGraphics.ImageOptions().width(50).height(50).preserveAspectRatio(false);

        String result = sixel.convertImage(testImage, options);
        assertNotNull(result);

        // Test with name option
        options = new TerminalGraphics.ImageOptions().name("test-image");
        result = sixel.convertImage(testImage, options);
        assertNotNull(result);
    }

    @Test
    void testTerminalGraphicsManagerBasicFunctionality() throws IOException {
        // Test that TerminalGraphicsManager methods exist and can be called
        Terminal terminal = TerminalBuilder.builder()
                .type("xterm")
                .streams(new ByteArrayInputStream(new byte[0]), new ByteArrayOutputStream())
                .build();

        // Test basic graphics support check
        TerminalGraphicsManager.isGraphicsSupported(terminal);
        // Don't assert the result since it depends on the environment

        // Test getting available protocols
        List<TerminalGraphics> protocols = TerminalGraphicsManager.getAvailableProtocols();
        assertNotNull(protocols);
        assertFalse(protocols.isEmpty());
    }

    @Test
    void testKittyGraphicsNeedQueryReply() throws IOException {
        // A terminal type that supports Kitty graphics, but no reply, as through a multiplexer
        try (Terminal ghosttyTerminal = TerminalBuilder.builder()
                .type("ghostty")
                .streams(new ByteArrayInputStream(new byte[0]), new ByteArrayOutputStream())
                .build()) {

            KittyGraphics kittyGraphics = new KittyGraphics();
            assertFalse(
                    kittyGraphics.isSupported(ghosttyTerminal),
                    "Kitty graphics must not be assumed without a reply to the query");
        }
    }

    @Test
    void testBasicTerminalTypesSkipRuntimeDetection() throws IOException {
        String[] basicTermTypes = {"dumb", "vt100", "vt102", "ansi"};
        KittyGraphics kittyGraphics = new KittyGraphics();
        ITerm2Graphics iterm2Graphics = new ITerm2Graphics();

        for (String termType : basicTermTypes) {
            try (Terminal terminal = TerminalBuilder.builder()
                    .type(termType)
                    .streams(new ByteArrayInputStream(new byte[0]), new ByteArrayOutputStream())
                    .build()) {

                assertFalse(kittyGraphics.isSupported(terminal), termType + " should not support Kitty graphics");
                assertFalse(iterm2Graphics.isSupported(terminal), termType + " should not support iTerm2 graphics");
            }
        }
    }

    @Test
    void testProtocolForcing() throws Exception {
        try (Terminal terminal = TerminalBuilder.builder().build()) {
            // Test forcing a specific protocol
            TerminalGraphicsManager.forceProtocol(TerminalGraphics.Protocol.SIXEL);

            Optional<TerminalGraphics> protocol = TerminalGraphicsManager.getBestProtocol(terminal);
            // Note: Even when forced, the protocol must still be supported by the terminal
            // If the protocol is returned, it must be the forced one
            if (protocol.isPresent()) {
                assertEquals(TerminalGraphics.Protocol.SIXEL, protocol.get().getProtocol());
                // And it must actually be supported
                assertTrue(protocol.get().isSupported(terminal));
            }

            // Reset to automatic detection
            TerminalGraphicsManager.forceProtocol(null);
        }
    }

    @Test
    void testProtocolNames() {
        assertEquals("kitty", TerminalGraphics.Protocol.KITTY.getName());
        assertEquals("iterm2", TerminalGraphics.Protocol.ITERM2.getName());
        assertEquals("sixel", TerminalGraphics.Protocol.SIXEL.getName());
    }

    @Test
    void testImageOptionsBuilder() {
        TerminalGraphics.ImageOptions options = new TerminalGraphics.ImageOptions()
                .width(100)
                .height(200)
                .name("test")
                .preserveAspectRatio(true)
                .inline(false);

        assertEquals(Integer.valueOf(100), options.getWidth());
        assertEquals(Integer.valueOf(200), options.getHeight());
        assertEquals("test", options.getName());
        assertEquals(Boolean.TRUE, options.getPreserveAspectRatio());
        assertEquals(Boolean.FALSE, options.getInline());
    }

    @Test
    void testDynamicProtocolRegistrationMaintainsPriorityOrder() throws IOException {
        // Create a mock high-priority protocol
        TerminalGraphics highPriorityProtocol = new TerminalGraphics() {
            @Override
            public Protocol getProtocol() {
                return Protocol.KITTY; // Reuse existing enum
            }

            @Override
            public boolean isSupported(Terminal terminal) {
                return true;
            }

            @Override
            public int getPriority() {
                return 95; // Higher than Kitty's 90
            }

            @Override
            public void displayImage(Terminal terminal, BufferedImage image) {}

            @Override
            public void displayImage(Terminal terminal, BufferedImage image, ImageOptions options) {}

            @Override
            public void displayImage(Terminal terminal, java.io.File file) {}

            @Override
            public void displayImage(Terminal terminal, java.io.File file, ImageOptions options) {}

            @Override
            public void displayImage(Terminal terminal, java.io.InputStream inputStream) {}

            @Override
            public void displayImage(Terminal terminal, java.io.InputStream inputStream, ImageOptions options) {}

            @Override
            public String convertImage(BufferedImage image, ImageOptions options) {
                return "";
            }
        };

        // Get initial protocol count
        int initialCount = TerminalGraphicsManager.getAvailableProtocols().size();

        // Register the high-priority protocol
        TerminalGraphicsManager.registerProtocol(highPriorityProtocol);

        // Verify it was NOT added (deduplication by Protocol enum)
        List<TerminalGraphics> protocols = TerminalGraphicsManager.getAvailableProtocols();
        assertEquals(initialCount, protocols.size(), "Protocol should not be added (duplicate KITTY)");

        // Verify priority ordering is still maintained (highest first)
        for (int i = 0; i < protocols.size() - 1; i++) {
            assertTrue(
                    protocols.get(i).getPriority() >= protocols.get(i + 1).getPriority(),
                    "Protocols should be sorted by priority (highest first). "
                            + "Protocol at index " + i + " has priority "
                            + protocols.get(i).getPriority()
                            + " but protocol at index " + (i + 1) + " has priority "
                            + protocols.get(i + 1).getPriority());
        }

        // Verify that attempting to register the same protocol again doesn't change the count
        TerminalGraphicsManager.registerProtocol(highPriorityProtocol);
        assertEquals(
                initialCount,
                TerminalGraphicsManager.getAvailableProtocols().size(),
                "Duplicate registration should be ignored");
    }

    @Test
    void testForcedProtocolChecksIsSupported() throws IOException {
        // Create a terminal for testing
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ByteArrayInputStream bais = new ByteArrayInputStream(new byte[0]);

        try (Terminal terminal = TerminalBuilder.builder()
                .streams(bais, baos)
                .type("xterm-256color")
                .build()) {
            // Force Kitty protocol
            TerminalGraphicsManager.forceProtocol(TerminalGraphics.Protocol.KITTY);

            // Get the best protocol - should check isSupported even though protocol is forced
            Optional<TerminalGraphics> protocol = TerminalGraphicsManager.getBestProtocol(terminal);

            // Since this is a basic xterm terminal without Kitty support,
            // getBestProtocol should return empty even though Kitty is forced
            // (because isSupported should be checked)
            // Note: This depends on KittyGraphics.isSupported() implementation
            // If the terminal doesn't support Kitty, it should return empty

            // The key point is that getBestProtocol should not return a protocol
            // that isSupported() returns false for, even when forced
            // If a protocol is returned, it must be supported
            protocol.ifPresent(terminalGraphics -> assertTrue(
                    terminalGraphics.isSupported(terminal), "Forced protocol should still check isSupported()"));
        } finally {
            // Clean up: reset forced protocol
            TerminalGraphicsManager.forceProtocol(null);
        }
    }

    @Test
    void testKittyImageNameStaysInsideControlData() throws IOException {
        KittyGraphics kitty = new KittyGraphics();
        TerminalGraphics.ImageOptions options = new TerminalGraphics.ImageOptions().name(ESCAPING_NAME);

        String sequence = kitty.convertImage(testImage, options);

        assertFalse(sequence.contains("\033]0;"), "image name must not inject an OSC into the emitted sequence");
        assertEquals(
                sequence.length() - 2,
                sequence.indexOf("\033\\"),
                "the only string terminator must be the one closing the APC frame");
    }

    @Test
    void testKittyChunkedImageNameStaysInsideControlData() throws IOException {
        KittyGraphics kitty = new KittyGraphics();
        TerminalGraphics.ImageOptions options = new TerminalGraphics.ImageOptions().name(ESCAPING_NAME);

        String sequence = kitty.convertImageChunked(testImage, options, 512);

        assertFalse(sequence.contains("\033]0;"), "image name must not inject an OSC into the emitted sequence");
    }

    @Test
    void testITerm2RejectsSizeThatLeavesTheSequence() {
        ITerm2Graphics iterm2 = new ITerm2Graphics();
        TerminalGraphics.ImageOptions options = new TerminalGraphics.ImageOptions();

        assertThrows(
                IllegalArgumentException.class,
                () -> iterm2.convertImageWithExtendedOptions(testImage, options, "50%\007\033]0;pwned\007", null));
        assertDoesNotThrow(() -> iterm2.convertImageWithExtendedOptions(testImage, options, "50%", null));
    }

    @Test
    void testITerm2RejectsPositionThatLeavesTheSequence() {
        ITerm2Graphics iterm2 = new ITerm2Graphics();
        TerminalGraphics.ImageOptions options = new TerminalGraphics.ImageOptions().inline(false);

        assertThrows(
                IllegalArgumentException.class,
                () -> iterm2.convertImageWithExtendedOptions(testImage, options, null, "center\007\033]0;pwned\007"));
        assertDoesNotThrow(() -> iterm2.convertImageWithExtendedOptions(testImage, options, null, "center"));
    }

    @Test
    void testITerm2RejectsSizeThatLeavesTheParameter() {
        ITerm2Graphics iterm2 = new ITerm2Graphics();
        TerminalGraphics.ImageOptions options = new TerminalGraphics.ImageOptions();

        assertThrows(
                IllegalArgumentException.class,
                () -> iterm2.convertImageWithExtendedOptions(testImage, options, "50%;inline=0", null));
        assertThrows(
                IllegalArgumentException.class,
                () -> iterm2.convertImageWithExtendedOptions(testImage, options, "50%:payload", null));
    }

    @Test
    void testITerm2RejectsPositionThatLeavesTheParameter() {
        ITerm2Graphics iterm2 = new ITerm2Graphics();
        TerminalGraphics.ImageOptions options = new TerminalGraphics.ImageOptions().inline(false);

        assertThrows(
                IllegalArgumentException.class,
                () -> iterm2.convertImageWithExtendedOptions(testImage, options, null, "center;inline=1"));
        assertThrows(
                IllegalArgumentException.class,
                () -> iterm2.convertImageWithExtendedOptions(testImage, options, null, "center:payload"));
    }
}
