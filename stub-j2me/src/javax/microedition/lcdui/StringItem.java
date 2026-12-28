// @version 1.0.0
package javax.microedition.lcdui;

public class StringItem extends Item {
    public StringItem(String label, String text) {}
    public StringItem(String label, String text, int appearanceMode) {}
    public String getText() { return ""; }
    public void setText(String text) {}
    public int getAppearanceMode() { return PLAIN; }
    public void setFont(Font font) {}
    public Font getFont() { return Font.getDefaultFont(); }
}
