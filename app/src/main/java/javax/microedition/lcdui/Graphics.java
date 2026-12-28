// @version 1.0.0
package javax.microedition.lcdui;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import javax.microedition.lcdui.game.Sprite;

public class Graphics {
    public static final int HCENTER = 1;
    public static final int VCENTER = 2;
    public static final int LEFT = 4;
    public static final int RIGHT = 8;
    public static final int TOP = 16;
    public static final int BOTTOM = 32;
    public static final int BASELINE = 64;
    public static final int SOLID = 0;
    public static final int DOTTED = 1;

    private final Canvas canvas;
    private final int surfaceW;
    private final int surfaceH;
    private final Paint drawPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG);

    private int color = 0xFF000000;
    private Font font = Font.getDefaultFont();
    private int strokeStyle = SOLID;
    private int tx = 0;
    private int ty = 0;
    private int clipX = 0;
    private int clipY = 0;
    private int clipW;
    private int clipH;

    public Graphics(Canvas canvas, int width, int height) {
        this.canvas = canvas;
        this.surfaceW = width;
        this.surfaceH = height;
        this.clipW = width;
        this.clipH = height;
        drawPaint.setColor(color);
        drawPaint.setStrokeWidth(1f);
        canvas.save();
    }

    public Canvas getAndroidCanvas() {
        return canvas;
    }

    public void resetForSurface(int width, int height) {
        canvas.restoreToCount(1);
        canvas.save();
        tx = 0;
        ty = 0;
        clipX = 0;
        clipY = 0;
        clipW = width;
        clipH = height;
        color = 0xFF000000;
        drawPaint.setColor(color);
        font = Font.getDefaultFont();
        setStrokeStyle(SOLID);
    }

    public void translate(int x, int y) {
        tx += x;
        ty += y;
        canvas.translate(x, y);
    }

    public int getTranslateX() { return tx; }
    public int getTranslateY() { return ty; }

    public int getColor() { return color & 0x00FFFFFF; }
    public int getRedComponent() { return (color >> 16) & 0xFF; }
    public int getGreenComponent() { return (color >> 8) & 0xFF; }
    public int getBlueComponent() { return color & 0xFF; }

    public int getGrayScale() {
        return (int) (0.299 * getRedComponent() + 0.587 * getGreenComponent() + 0.114 * getBlueComponent());
    }

    public void setColor(int red, int green, int blue) {
        setColor(((red & 0xFF) << 16) | ((green & 0xFF) << 8) | (blue & 0xFF));
    }

    public void setColor(int RGB) {
        color = 0xFF000000 | RGB;
        drawPaint.setColor(color);
    }

    public void setGrayScale(int value) {
        int v = value & 0xFF;
        setColor(v, v, v);
    }

    public Font getFont() { return font; }

    public void setFont(Font font) {
        this.font = font != null ? font : Font.getDefaultFont();
    }

    public int getStrokeStyle() { return strokeStyle; }

    public void setStrokeStyle(int style) {
        this.strokeStyle = style;
        if (style == DOTTED) {
            drawPaint.setPathEffect(new DashPathEffect(new float[]{3f, 3f}, 0f));
        } else {
            drawPaint.setPathEffect(null);
        }
    }

    public int getClipX() { return clipX - tx; }
    public int getClipY() { return clipY - ty; }
    public int getClipWidth() { return clipW; }
    public int getClipHeight() { return clipH; }

    public void clipRect(int x, int y, int width, int height) {
        int nx = Math.max(clipX, x + tx);
        int ny = Math.max(clipY, y + ty);
        int nr = Math.min(clipX + clipW, x + tx + width);
        int nb = Math.min(clipY + clipH, y + ty + height);
        clipX = nx;
        clipY = ny;
        clipW = Math.max(0, nr - nx);
        clipH = Math.max(0, nb - ny);
        canvas.restore();
        canvas.save();
        canvas.clipRect(clipX, clipY, clipX + clipW, clipY + clipH);
        canvas.translate(tx, ty);
    }

    public void setClip(int x, int y, int width, int height) {
        clipX = x + tx;
        clipY = y + ty;
        clipW = Math.max(0, width);
        clipH = Math.max(0, height);
        canvas.restore();
        canvas.save();
        canvas.clipRect(clipX, clipY, clipX + clipW, clipY + clipH);
        canvas.translate(tx, ty);
    }

    public void drawLine(int x1, int y1, int x2, int y2) {
        drawPaint.setStyle(Paint.Style.STROKE);
        canvas.drawLine(x1, y1, x2, y2, drawPaint);
    }

    public void fillRect(int x, int y, int width, int height) {
        if (width <= 0 || height <= 0) return;
        drawPaint.setStyle(Paint.Style.FILL);
        canvas.drawRect(x, y, x + width, y + height, drawPaint);
    }

    public void drawRect(int x, int y, int width, int height) {
        if (width < 0 || height < 0) return;
        drawPaint.setStyle(Paint.Style.STROKE);
        canvas.drawRect(x, y, x + width, y + height, drawPaint);
    }

    public void drawRoundRect(int x, int y, int width, int height, int arcWidth, int arcHeight) {
        drawPaint.setStyle(Paint.Style.STROKE);
        canvas.drawRoundRect(new RectF(x, y, x + width, y + height), arcWidth / 2f, arcHeight / 2f, drawPaint);
    }

    public void fillRoundRect(int x, int y, int width, int height, int arcWidth, int arcHeight) {
        drawPaint.setStyle(Paint.Style.FILL);
        canvas.drawRoundRect(new RectF(x, y, x + width, y + height), arcWidth / 2f, arcHeight / 2f, drawPaint);
    }

    public void fillArc(int x, int y, int width, int height, int startAngle, int arcAngle) {
        drawPaint.setStyle(Paint.Style.FILL);
        canvas.drawArc(new RectF(x, y, x + width, y + height), -startAngle, -arcAngle, true, drawPaint);
    }

    public void drawArc(int x, int y, int width, int height, int startAngle, int arcAngle) {
        drawPaint.setStyle(Paint.Style.STROKE);
        canvas.drawArc(new RectF(x, y, x + width, y + height), -startAngle, -arcAngle, false, drawPaint);
    }

    public void fillTriangle(int x1, int y1, int x2, int y2, int x3, int y3) {
        drawPaint.setStyle(Paint.Style.FILL);
        Path p = new Path();
        p.moveTo(x1, y1);
        p.lineTo(x2, y2);
        p.lineTo(x3, y3);
        p.close();
        canvas.drawPath(p, drawPaint);
    }

    public void drawString(String str, int x, int y, int anchor) {
        if (str == null || str.isEmpty()) return;
        Paint tp = font.getPaint();
        tp.setColor(color);
        if (anchor == 0) anchor = TOP | LEFT;

        float dx = x;
        if ((anchor & HCENTER) != 0) dx -= tp.measureText(str) / 2f;
        else if ((anchor & RIGHT) != 0) dx -= tp.measureText(str);

        Paint.FontMetricsInt fm = tp.getFontMetricsInt();
        float dy = y;
        if ((anchor & TOP) != 0) dy -= fm.ascent;
        else if ((anchor & VCENTER) != 0) dy -= (fm.ascent + fm.descent) / 2f;
        else if ((anchor & BOTTOM) != 0) dy -= fm.descent;

        canvas.drawText(str, dx, dy, tp);
    }

    public void drawSubstring(String str, int offset, int len, int x, int y, int anchor) {
        if (str == null) return;
        drawString(str.substring(offset, offset + len), x, y, anchor);
    }

    public void drawChar(char character, int x, int y, int anchor) {
        drawString(String.valueOf(character), x, y, anchor);
    }

    public void drawChars(char[] data, int offset, int length, int x, int y, int anchor) {
        if (data == null) return;
        drawString(new String(data, offset, length), x, y, anchor);
    }

    public void drawImage(Image img, int x, int y, int anchor) {
        if (img == null) throw new NullPointerException();
        if (anchor == 0) anchor = TOP | LEFT;
        Bitmap b = img.getBitmap();
        int dx = x;
        int dy = y;
        if ((anchor & HCENTER) != 0) dx -= b.getWidth() / 2;
        else if ((anchor & RIGHT) != 0) dx -= b.getWidth();
        if ((anchor & VCENTER) != 0) dy -= b.getHeight() / 2;
        else if ((anchor & BOTTOM) != 0) dy -= b.getHeight();
        canvas.drawBitmap(b, dx, dy, bmpPaint);
    }

    public void drawRegion(Image src, int x_src, int y_src, int width, int height, int transform, int x_dest, int y_dest, int anchor) {
        if (src == null) throw new NullPointerException();
        if (width <= 0 || height <= 0) return;
        if (anchor == 0) anchor = TOP | LEFT;

        boolean swap = transform == Sprite.TRANS_ROT90 || transform == Sprite.TRANS_ROT270 ||
                transform == Sprite.TRANS_MIRROR_ROT90 || transform == Sprite.TRANS_MIRROR_ROT270;
        int destW = swap ? height : width;
        int destH = swap ? width : height;

        int dx = x_dest;
        int dy = y_dest;
        if ((anchor & HCENTER) != 0) dx -= destW / 2;
        else if ((anchor & RIGHT) != 0) dx -= destW;
        if ((anchor & VCENTER) != 0) dy -= destH / 2;
        else if ((anchor & BOTTOM) != 0) dy -= destH;

        if (transform == Sprite.TRANS_NONE) {
            Rect s = new Rect(x_src, y_src, x_src + width, y_src + height);
            Rect d = new Rect(dx, dy, dx + width, dy + height);
            canvas.drawBitmap(src.getBitmap(), s, d, bmpPaint);
        } else {
            Matrix m = Image.matrixForTransform(transform);
            Bitmap sub = Bitmap.createBitmap(src.getBitmap(), x_src, y_src, width, height, m, false);
            canvas.drawBitmap(sub, dx, dy, bmpPaint);
            if (sub != src.getBitmap()) sub.recycle();
        }
    }

    public void copyArea(int x_src, int y_src, int width, int height, int x_dest, int y_dest, int anchor) {
        // Fallback an toàn cho vùng bộ đệm
    }

    public void drawRGB(int[] rgbData, int offset, int scanlength, int x, int y, int width, int height, boolean processAlpha) {
        if (rgbData == null) throw new NullPointerException();
        if (width <= 0 || height <= 0) return;
        if (!processAlpha) {
            int[] opaque = new int[width * height];
            for (int row = 0; row < height; row++) {
                int srcOff = offset + row * scanlength;
                for (int col = 0; col < width; col++) {
                    opaque[row * width + col] = rgbData[srcOff + col] | 0xFF000000;
                }
            }
            canvas.drawBitmap(opaque, 0, width, x, y, width, height, true, bmpPaint);
        } else {
            canvas.drawBitmap(rgbData, offset, scanlength, x, y, width, height, true, bmpPaint);
        }
    }

    public int getDisplayColor(int color) {
        return color;
    }
}
