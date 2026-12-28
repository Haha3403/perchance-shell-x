// @version 1.0.0
package javax.microedition.lcdui.game;

import java.util.ArrayList;
import javax.microedition.lcdui.Graphics;
import javax.microedition.lcdui.Image;

public class TiledLayer extends Layer {
    private final int columns;
    private final int rows;
    private final int[][] grid;
    private final ArrayList<Integer> animatedTiles = new ArrayList<>();
    private Image tileSet;
    private int cellWidth;
    private int cellHeight;
    private int tileCols;
    private int staticTileCount;

    public TiledLayer(int columns, int rows, Image image, int tileWidth, int tileHeight) {
        super(columns * tileWidth, rows * tileHeight);
        if (columns < 1 || rows < 1) throw new IllegalArgumentException();
        this.columns = columns;
        this.rows = rows;
        this.grid = new int[rows][columns];
        setStaticTileSet(image, tileWidth, tileHeight);
    }

    public int createAnimatedTile(int staticTileIndex) {
        animatedTiles.add(staticTileIndex);
        return -animatedTiles.size();
    }

    public void setAnimatedTile(int animatedTileIndex, int staticTileIndex) {
        int idx = -animatedTileIndex - 1;
        if (idx >= 0 && idx < animatedTiles.size()) {
            animatedTiles.set(idx, staticTileIndex);
        }
    }

    public int getAnimatedTile(int animatedTileIndex) {
        int idx = -animatedTileIndex - 1;
        return (idx >= 0 && idx < animatedTiles.size()) ? animatedTiles.get(idx) : 0;
    }

    public void setCell(int col, int row, int tileIndex) {
        grid[row][col] = tileIndex;
    }

    public int getCell(int col, int row) {
        return grid[row][col];
    }

    public void fillCells(int col, int row, int numCols, int numRows, int tileIndex) {
        for (int r = row; r < row + numRows; r++) {
            for (int c = col; c < col + numCols; c++) {
                grid[r][c] = tileIndex;
            }
        }
    }

    public final int getCellWidth() { return cellWidth; }
    public final int getCellHeight() { return cellHeight; }
    public final int getColumns() { return columns; }
    public final int getRows() { return rows; }

    public void setStaticTileSet(Image image, int tileWidth, int tileHeight) {
        if (image == null) throw new NullPointerException();
        if (tileWidth < 1 || tileHeight < 1) throw new IllegalArgumentException();
        this.tileSet = image;
        this.cellWidth = tileWidth;
        this.cellHeight = tileHeight;
        this.width = columns * tileWidth;
        this.height = rows * tileHeight;
        this.tileCols = Math.max(1, image.getWidth() / tileWidth);
        int tileRows = Math.max(1, image.getHeight() / tileHeight);
        this.staticTileCount = tileCols * tileRows;
    }

    @Override
    public final void paint(Graphics g) {
        if (!visible || tileSet == null) return;
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < columns; c++) {
                int idx = grid[r][c];
                if (idx < 0) idx = getAnimatedTile(idx);
                if (idx <= 0 || idx > staticTileCount) continue;
                int zeroIdx = idx - 1;
                int sx = (zeroIdx % tileCols) * cellWidth;
                int sy = (zeroIdx / tileCols) * cellHeight;
                g.drawRegion(
                        tileSet, sx, sy, cellWidth, cellHeight,
                        Sprite.TRANS_NONE, x + c * cellWidth, y + r * cellHeight,
                        Graphics.TOP | Graphics.LEFT
                );
            }
        }
    }
}
