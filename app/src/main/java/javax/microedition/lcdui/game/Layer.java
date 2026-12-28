// @version 1.0.0
package javax.microedition.lcdui.game;

import javax.microedition.lcdui.Graphics;

public abstract class Layer {
    int x = 0;
    int y = 0;
    int width = 0;
    int height = 0;
    boolean visible = true;

    Layer(int width, int height) {
        this.width = Math.max(0, width);
        this.height = Math.max(0, height);
    }

    public void setPosition(int x, int y) {
        this.x = x;
        this.y = y;
    }

    public void move(int dx, int dy) {
        this.x += dx;
        this.y += dy;
    }

    public final int getX() { return x; }
    public final int getY() { return y; }
    public final int getWidth() { return width; }
    public final int getHeight() { return height; }
    public void setVisible(boolean visible) { this.visible = visible; }
    public final boolean isVisible() { return visible; }

    public abstract void paint(Graphics g);
}
