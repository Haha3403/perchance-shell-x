// @version 1.0.0
package javax.microedition.lcdui;

public class StringItem extends Item {
    private volatile String text;
    private final int appearanceMode;
    private volatile Font font = Font.getDefaultFont();

    public StringItem(String label, String text) {
        this(label, text, PLAIN);
    }

    public StringItem(String label, String text, int appearanceMode) {
        setLabel(label);
        this.text = text != null ? text : "";
        this.appearanceMode = appearanceMode;
    }

    public String getText() { return text; }

    public void setText(String text) {
        this.text = text != null ? text : "";
        invalidate();
    }

    public int getAppearanceMode() { return appearanceMode; }
    public void setFont(Font font) { this.font = font != null ? font : Font.getDefaultFont(); invalidate(); }
    public Font getFont() { return font; }

    @Override
    int hostPaint(Graphics g, int x, int y, int maxW, boolean focused) {
        int curY = y;
        String lbl = getLabel();
        if (lbl != null && !lbl.isEmpty()) {
            g.setFont(Font.getFont(Font.FACE_SYSTEM, Font.STYLE_BOLD, Font.SIZE_SMALL));
            g.setColor(0x94A3B8);
            g.drawString(lbl, x, curY, Graphics.TOP | Graphics.LEFT);
            curY += 15;
        }
        g.setFont(font);
        if (appearanceMode == BUTTON) {
            g.setColor(focused ? 0x0D9488 : 0x334155);
            g.fillRoundRect(x, curY, Math.min(maxW, Math.max(80, font.stringWidth(text) + 18)), 24, 8, 8);
            g.setColor(0xFFFFFF);
            g.drawString(text, x + 9, curY + 4, Graphics.TOP | Graphics.LEFT);
            curY += 28;
        } else {
            g.setColor(focused ? 0x5EEAD4 : 0xF1F5F9);
            for (String line : wrapText(text, maxW, font)) {
                g.drawString(line, x, curY, Graphics.TOP | Graphics.LEFT);
                curY += font.getHeight() + 2;
            }
        }
        return Math.max(18, curY - y + 4);
    }

    static java.util.List<String> wrapText(String s, int maxW, Font f) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (s == null || s.isEmpty()) return out;
        for (String para : s.split("\n")) {
            if (para.isEmpty()) { out.add(""); continue; }
            StringBuilder line = new StringBuilder();
            for (String word : para.split(" ")) {
                String candidate = line.length() == 0 ? word : line + " " + word;
                if (f.stringWidth(candidate) > maxW && line.length() > 0) {
                    out.add(line.toString());
                    line = new StringBuilder(word);
                } else {
                    line = new StringBuilder(candidate);
                }
            }
            if (line.length() > 0) out.add(line.toString());
        }
        return out;
    }
}
