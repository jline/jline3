/*
 * Copyright (c) the original author(s).
 *
 * This software is distributable under the BSD license. See the terms of the
 * BSD license in the documentation provided with this software.
 *
 * https://opensource.org/licenses/BSD-3-Clause
 */
package org.jline.terminal.impl;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;

import org.jline.terminal.CellSize;
import org.jline.terminal.Terminal;

/**
 * Common interface for terminal graphics protocols.
 *
 * <p>This interface provides a unified API for displaying images in terminals
 * using various graphics protocols such as Sixel, Kitty Graphics Protocol,
 * and iTerm2 Inline Images Protocol.</p>
 *
 * <p>Different terminals support different graphics protocols:</p>
 * <ul>
 *   <li><strong>Sixel</strong> - Supported by xterm, iTerm2, foot, WezTerm, etc.</li>
 *   <li><strong>Kitty Graphics Protocol</strong> - Supported by Kitty, Ghostty, WezTerm</li>
 *   <li><strong>iTerm2 Inline Images</strong> - Supported by iTerm2</li>
 * </ul>
 *
 * <p>The implementation automatically detects which protocols are supported
 * and uses the best available option.</p>
 *
 * @since 3.30.0
 */
public interface TerminalGraphics {

    /**
     * Graphics protocol types supported by terminals.
     */
    enum Protocol {
        /** Sixel graphics protocol - widely supported */
        SIXEL("sixel"),

        /** Kitty graphics protocol - modern, feature-rich */
        KITTY("kitty"),

        /** iTerm2 inline images protocol - iTerm2 specific */
        ITERM2("iterm2");

        private final String name;

        Protocol(String name) {
            this.name = name;
        }

        public String getName() {
            return name;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    /**
     * Image display options for controlling how images are rendered.
     */
    class ImageOptions {
        private Integer width;
        private Integer height;
        private Boolean preserveAspectRatio = true;
        private Boolean inline = true;
        private Boolean moveCursor = true;
        private CellSize cellSize;
        private String name;

        public ImageOptions() {}

        /**
         * Sets the width to draw the image at, in character cells.
         *
         * <p>Sixel has no cell units, so it converts cells to pixels with the cell size
         * from {@link #cellSize(CellSize)}, or else, when displaying, from
         * {@link Terminal#getCellSize()}. If neither is known, Sixel treats the value as
         * pixels.</p>
         *
         * @param width the width in cells
         * @return these options
         */
        public ImageOptions width(int width) {
            this.width = width;
            return this;
        }

        /**
         * Sets the height to draw the image at, in character cells. Sixel converts
         * cells to pixels as described in {@link #width(int)}.
         *
         * @param height the height in cells
         * @return these options
         */
        public ImageOptions height(int height) {
            this.height = height;
            return this;
        }

        /**
         * Sets the width and height to draw the image at, in character cells. With
         * {@link #preserveAspectRatio(boolean)} on, the default, the image is scaled
         * to fit inside that area. Kitty needs the cell size for that, from
         * {@link #cellSize(CellSize)} or {@link Terminal#getCellSize()}; without it,
         * Kitty fills the area. Sixel converts cells to pixels as described in
         * {@link #width(int)}.
         *
         * @param width the width in cells
         * @param height the height in cells
         * @return these options
         */
        public ImageOptions size(int width, int height) {
            this.width = width;
            this.height = height;
            return this;
        }

        public ImageOptions preserveAspectRatio(boolean preserve) {
            this.preserveAspectRatio = preserve;
            return this;
        }

        public ImageOptions inline(boolean inline) {
            this.inline = inline;
            return this;
        }

        public ImageOptions name(String name) {
            this.name = name;
            return this;
        }

        /**
         * Sets whether the cursor moves past the image after drawing it, as it does
         * by default. With {@code false}, the cursor stays where it was, so text can
         * be printed beside the image.
         *
         * <p>Kitty leaves the cursor in place itself. Other protocols save the cursor
         * before the image and restore it after, which returns it to the same
         * position on the screen, even if drawing the image scrolled the screen.</p>
         *
         * @param moveCursor {@code false} to leave the cursor where it was
         * @return these options
         * @since 4.8.0
         */
        public ImageOptions moveCursor(boolean moveCursor) {
            this.moveCursor = moveCursor;
            return this;
        }

        /**
         * Sets the terminal's cell size, to turn sizes in cells into pixels where a
         * protocol needs it. Without it, displaying an image uses
         * {@link Terminal#getCellSize()}. Where that returns {@code null}, a caller that
         * knows nothing else is reading input can get it from
         * {@link Terminal#queryCellSize()}.
         *
         * @param cellSize the cell size in pixels
         * @return these options
         * @since 4.8.0
         */
        public ImageOptions cellSize(CellSize cellSize) {
            this.cellSize = cellSize;
            return this;
        }

        // Getters
        public Integer getWidth() {
            return width;
        }

        public Integer getHeight() {
            return height;
        }

        public Boolean getPreserveAspectRatio() {
            return preserveAspectRatio;
        }

        public Boolean getInline() {
            return inline;
        }

        /**
         * Returns whether the cursor moves past the image after drawing it.
         *
         * @return {@code false} if the cursor stays where it was
         * @since 4.8.0
         */
        public Boolean getMoveCursor() {
            return moveCursor;
        }

        /**
         * Returns the cell size set with {@link #cellSize(CellSize)}.
         *
         * @return the cell size, or {@code null} if not set
         * @since 4.8.0
         */
        public CellSize getCellSize() {
            return cellSize;
        }

        public String getName() {
            return name;
        }
    }

    /**
     * Gets the graphics protocol type supported by this implementation.
     *
     * @return the protocol type
     */
    Protocol getProtocol();

    /**
     * Checks if this graphics protocol is supported by the given terminal.
     *
     * @param terminal the terminal to check
     * @return true if the protocol is supported, false otherwise
     */
    boolean isSupported(Terminal terminal);

    /**
     * Gets the priority of this protocol for automatic selection.
     * Higher values indicate higher priority.
     *
     * @return the priority value (0-100)
     */
    int getPriority();

    /**
     * Displays a BufferedImage on the terminal using this graphics protocol.
     *
     * @param terminal the terminal to display the image on
     * @param image the image to display
     * @throws IOException if an I/O error occurs
     * @throws UnsupportedOperationException if the protocol is not supported
     */
    void displayImage(Terminal terminal, BufferedImage image) throws IOException;

    /**
     * Displays a BufferedImage on the terminal with custom options.
     *
     * @param terminal the terminal to display the image on
     * @param image the image to display
     * @param options display options for the image
     * @throws IOException if an I/O error occurs
     * @throws UnsupportedOperationException if the protocol is not supported
     */
    void displayImage(Terminal terminal, BufferedImage image, ImageOptions options) throws IOException;

    /**
     * Displays an image file on the terminal.
     *
     * @param terminal the terminal to display the image on
     * @param file the image file to display
     * @throws IOException if an I/O error occurs
     * @throws UnsupportedOperationException if the protocol is not supported
     */
    void displayImage(Terminal terminal, File file) throws IOException;

    /**
     * Displays an image file on the terminal with custom options.
     *
     * @param terminal the terminal to display the image on
     * @param file the image file to display
     * @param options display options for the image
     * @throws IOException if an I/O error occurs
     * @throws UnsupportedOperationException if the protocol is not supported
     */
    void displayImage(Terminal terminal, File file, ImageOptions options) throws IOException;

    /**
     * Displays an image from an input stream on the terminal.
     *
     * @param terminal the terminal to display the image on
     * @param inputStream the input stream containing the image data
     * @throws IOException if an I/O error occurs
     * @throws UnsupportedOperationException if the protocol is not supported
     */
    void displayImage(Terminal terminal, InputStream inputStream) throws IOException;

    /**
     * Displays an image from an input stream on the terminal with custom options.
     *
     * @param terminal the terminal to display the image on
     * @param inputStream the input stream containing the image data
     * @param options display options for the image
     * @throws IOException if an I/O error occurs
     * @throws UnsupportedOperationException if the protocol is not supported
     */
    void displayImage(Terminal terminal, InputStream inputStream, ImageOptions options) throws IOException;

    /**
     * Converts an image to the protocol-specific format.
     * This method is useful for debugging or when you need the raw protocol data.
     *
     * @param image the image to convert
     * @param options display options for the image
     * @return the protocol-specific representation of the image
     * @throws IOException if an I/O error occurs
     */
    String convertImage(BufferedImage image, ImageOptions options) throws IOException;
}
