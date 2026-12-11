/*
 * Copyright (c) the original author(s).
 *
 * This software is distributable under the BSD license. See the terms of the
 * BSD license in the documentation provided with this software.
 *
 * https://opensource.org/licenses/BSD-3-Clause
 */
package org.jline.terminal.impl;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import org.jline.terminal.CellSize;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link CellSize} and {@link org.jline.terminal.Terminal#queryCellSize()}.
 */
class CellSizeTest {

    @Test
    void fromWindowSizeDividesPixelsByCells() {
        assertEquals(CellSize.of(8, 19), CellSize.fromWindowSize(117, 21, 936, 399));
    }

    @Test
    void fromWindowSizeWithoutPixelsIsUnknown() {
        assertNull(CellSize.fromWindowSize(80, 24, 0, 0));
        assertNull(CellSize.fromWindowSize(80, 24, 640, 0));
        assertNull(CellSize.fromWindowSize(0, 0, 640, 480));
    }

    @Test
    void cellSizeMustBePositive() {
        assertThrows(IllegalArgumentException.class, () -> CellSize.of(0, 16));
        assertThrows(IllegalArgumentException.class, () -> CellSize.of(8, -1));
    }

    @Test
    void parsesCellSizeReport() {
        assertEquals(CellSize.of(8, 19), AbstractTerminal.parseCellSize("\033[6;19;8t\033[?62;22c"));
    }

    @Test
    void ignoresResponseWithoutCellSizeReport() {
        assertNull(AbstractTerminal.parseCellSize("\033[?62;22c"));
        assertNull(AbstractTerminal.parseCellSize("\033[6;0;8t\033[?62c"));
    }

    @Test
    void queriesTerminalForCellSize() throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (LineDisciplineTerminal terminal =
                new LineDisciplineTerminal("test", "xterm-256color", output, StandardCharsets.UTF_8)) {
            terminal.processInputBytes("\033[6;19;8t\033[?62;22c".getBytes(StandardCharsets.UTF_8));

            assertEquals(CellSize.of(8, 19), terminal.queryCellSize());
            assertTrue(output.toString(StandardCharsets.UTF_8).contains("\033[16t\033[c"));
        }
    }

    @Test
    void cellSizeIsUnknownWhenTerminalAnswersOnlyDeviceAttributes() throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (LineDisciplineTerminal terminal =
                new LineDisciplineTerminal("test", "xterm-256color", output, StandardCharsets.UTF_8)) {
            terminal.processInputBytes("\033[?62;22c".getBytes(StandardCharsets.UTF_8));

            assertNull(terminal.queryCellSize());
        }
    }

    @Test
    void getCellSizeNeverQueries() throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (LineDisciplineTerminal terminal =
                new LineDisciplineTerminal("test", "xterm-256color", output, StandardCharsets.UTF_8)) {
            assertNull(terminal.getCellSize());
            assertEquals("", output.toString(StandardCharsets.UTF_8));
        }
    }

    @Test
    void dumbTerminalIsNotQueried() throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (LineDisciplineTerminal terminal =
                new LineDisciplineTerminal("test", AbstractTerminal.TYPE_DUMB, output, StandardCharsets.UTF_8)) {
            assertNull(terminal.queryCellSize());
            assertEquals("", output.toString(StandardCharsets.UTF_8));
        }
    }
}
