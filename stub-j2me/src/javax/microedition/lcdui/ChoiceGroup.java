// @version 1.0.0
package javax.microedition.lcdui;

public class ChoiceGroup extends Item implements Choice {
    public ChoiceGroup(String label, int choiceType) {}
    public ChoiceGroup(String label, int choiceType, String[] stringElements, Image[] imageElements) {}
    public int size() { return 0; }
    public String getString(int elementNum) { return ""; }
    public Image getImage(int elementNum) { return null; }
    public int append(String stringPart, Image imagePart) { return 0; }
    public void insert(int elementNum, String stringPart, Image imagePart) {}
    public void delete(int elementNum) {}
    public void deleteAll() {}
    public void set(int elementNum, String stringPart, Image imagePart) {}
    public boolean isSelected(int elementNum) { return false; }
    public int getSelectedIndex() { return -1; }
    public int getSelectedFlags(boolean[] selectedArray_return) { return 0; }
    public void setSelectedIndex(int elementNum, boolean selected) {}
    public void setSelectedFlags(boolean[] selectedArray) {}
    public void setFitPolicy(int fitPolicy) {}
    public int getFitPolicy() { return TEXT_WRAP_DEFAULT; }
    public void setFont(int elementNum, Font font) {}
    public Font getFont(int elementNum) { return Font.getDefaultFont(); }
}
