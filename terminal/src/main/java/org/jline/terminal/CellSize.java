/*
 * Copyright (c) the original author(s).
 *
 * This software is distributable under the BSD license. See the terms of the
 * BSD license in the documentation provided with this software.
 *
 * https://opensource.org/licenses/BSD-3-Clause
 */
package org.jline.terminal;

/**
 * The size of one character cell of a terminal, in pixels.
 *
 * <p>
 * Programs that draw images need it to turn a size in cells into a size in pixels.
 * Obtain it from {@link Terminal#getCellSize()}.
 * </p>
 *
 * @see Terminal#getCellSize()
 * @since 4.8.0
 */
public final class CellSize {

    private final int width;
    private final int height;

    private CellSize(int width, int height) {
        this.width = width;
        this.height = height;
    }

    /**
     * Creates a cell size.
     *
     * @param width the width of a cell in pixels, greater than zero
     * @param height the height of a cell in pixels, greater than zero
     * @return the cell size
     * @throws IllegalArgumentException if {@code width} or {@code height} is not greater than zero
     */
    public static CellSize of(int width, int height) {
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("Cell size must be positive: " + width + "x" + height);
        }
        return new CellSize(width, height);
    }

    /**
     * Computes the cell size from a window size in cells and in pixels, as
     * {@code TIOCGWINSZ} reports them.
     *
     * @param columns the window width in cells
     * @param rows the window height in cells
     * @param pixelWidth the window width in pixels, or 0 if not reported
     * @param pixelHeight the window height in pixels, or 0 if not reported
     * @return the cell size, or {@code null} if a value is missing or a cell would be
     *     smaller than a pixel
     */
    public static CellSize fromWindowSize(int columns, int rows, int pixelWidth, int pixelHeight) {
        if (columns <= 0 || rows <= 0 || pixelWidth < columns || pixelHeight < rows) {
            return null;
        }
        return new CellSize(pixelWidth / columns, pixelHeight / rows);
    }

    /**
     * Returns the width of a cell in pixels.
     *
     * @return the width in pixels
     */
    public int getWidth() {
        return width;
    }

    /**
     * Returns the height of a cell in pixels.
     *
     * @return the height in pixels
     */
    public int getHeight() {
        return height;
    }

    @Override
    public boolean equals(Object o) {
        if (o instanceof CellSize) {
            CellSize other = (CellSize) o;
            return width == other.width && height == other.height;
        }
        return false;
    }

    @Override
    public int hashCode() {
        return width * 31 + height;
    }

    @Override
    public String toString() {
        return "CellSize[width=" + width + ", height=" + height + ']';
    }
}
