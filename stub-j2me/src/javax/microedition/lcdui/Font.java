// @version 1.0.0
package javax.microedition.lcdui;

public final class Font {
    public static final int STYLE_PLAIN = 0;
    public static final int STYLE_BOLD = 1;
    public static final int STYLE_ITALIC = 2;
    public static final int STYLE_UNDERLINED = 4;
    public static final int SIZE_SMALL = 8;
    public static final int SIZE_MEDIUM = 0;
    public static final int SIZE_LARGE = 16;
    public static final int FACE_SYSTEM = 0;
    public static final int FACE_MONOSPACE = 32;
    public static final int FACE_PROPORTIONAL = 64;
    public static final int FONT_STATIC_TEXT = 0;
    public static final int FONT_INPUT_TEXT = 1;

    private Font() {}
    public static Font getFont(int fontSpecifier) { return new Font(); }
    public static Font getDefaultFont() { return new Font(); }
    public static Font getFont(int face, int style, int size) { return new Font(); }
    public int getStyle() { return STYLE_PLAIN; }
    public int getSize() { return SIZE_MEDIUM; }
    public int getFace() { return FACE_SYSTEM; }
    public boolean isPlain() { return true; }
    public boolean isBold() { return false; }
    public boolean isItalic() { return false; }
    public boolean isUnderlined() { return false; }
    public int getHeight() { return 16; }
    public int getBaselinePosition() { return 12; }
    public int charWidth(char ch) { return 8; }
    public int charsWidth(char[] ch, int offset, int length) { return length * 8; }
    public int stringWidth(String str) { return str == null ? 0 : str.length() * 8; }
    public int substringWidth(String str, int offset, int len) { return len * 8; }
}
