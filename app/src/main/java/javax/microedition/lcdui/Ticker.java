// @version 1.0.0
package javax.microedition.lcdui;

public class Ticker {
    private volatile String text;

    public Ticker(String str) {
        this.text = str != null ? str : "";
    }

    public void setString(String str) {
        this.text = str != null ? str : "";
    }

    public String getString() {
        return text;
    }
}
