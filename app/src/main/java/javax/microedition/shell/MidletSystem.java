// @version 1.0.0
package javax.microedition.shell;

public class MidletSystem {
    public static String getProperty(String key) {
        if (key == null) return null;
        switch (key) {
            case "microedition.encoding":
                return "UTF-8";
            case "microedition.profiles":
                return "MIDP-2.0";
            case "microedition.configuration":
                return "CLDC-1.1";
            case "microedition.platform":
                return "PerchanceShell";
            case "microedition.locale":
                return "en-US";
            case "microedition.commports":
                return "";
            case "microedition.hostname":
                return "localhost";
            default:
                return System.getProperty(key);
        }
    }
}
