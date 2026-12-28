// @version 1.0.0
package javax.microedition.lcdui;

import java.util.ArrayList;

public class Form extends Screen {
    private final ArrayList<Item> items = new ArrayList<>();
    private final ArrayList<int[]> itemBounds = new ArrayList<>();
    private volatile ItemStateListener itemStateListener;
    private int focusedIndex = 0;
    private int scrollY = 0;

    public Form(String title) {
        setTitle(title);
    }

    public Form(String title, Item[] items) {
        setTitle(title);
        if (items != null) {
            for (Item it : items) {
                if (it != null) append(it);
            }
        }
    }

    public synchronized int append(Item item) {
        if (item == null) throw new NullPointerException();
        item.hostSetOwner(this);
        items.add(item);
        int idx = items.size() - 1;
        refreshIfVisible();
        return idx;
    }

    public int append(String str) {
        return append(new StringItem(null, str));
    }

    public int append(Image img) {
        return append(new ImageItem(null, img, ImageItem.LAYOUT_DEFAULT, null));
    }

    public synchronized void insert(int itemNum, Item item) {
        if (item == null) throw new NullPointerException();
        item.hostSetOwner(this);
        items.add(itemNum, item);
        refreshIfVisible();
    }

    public synchronized void delete(int itemNum) {
        Item removed = items.remove(itemNum);
        if (removed != null) removed.hostSetOwner(null);
        if (focusedIndex >= items.size()) focusedIndex = Math.max(0, items.size() - 1);
        refreshIfVisible();
    }

    public synchronized void deleteAll() {
        for (Item it : items) it.hostSetOwner(null);
        items.clear();
        focusedIndex = 0;
        scrollY = 0;
        refreshIfVisible();
    }

    public synchronized void set(int itemNum, Item item) {
        if (item == null) throw new NullPointerException();
        Item old = items.get(itemNum);
        if (old != null) old.hostSetOwner(null);
        item.hostSetOwner(this);
        items.set(itemNum, item);
        refreshIfVisible();
    }

    public synchronized Item get(int itemNum) {
        return items.get(itemNum);
    }

    public synchronized int size() {
        return items.size();
    }

    public void setItemStateListener(ItemStateListener iListener) {
        this.itemStateListener = iListener;
    }

    void hostNotifyItemChanged(Item item) {
        ItemStateListener l = this.itemStateListener;
        if (l != null && item != null) {
            l.itemStateChanged(item);
        }
        refreshIfVisible();
    }

    private void refreshIfVisible() {
        Display d = hostGetOwnerDisplay();
        if (d != null && d.getCurrent() == this) {
            d.requestRender();
        }
    }

    @Override
    protected synchronized void hostPaint(Graphics g, int w, int h) {
        super.hostPaint(g, w, h);
        int topY = drawHeader(g, w) + 4;
        int bottomLimit = hostGetCommands().isEmpty() ? h - 4 : h - 28;
        g.setClip(0, topY, w, Math.max(1, bottomLimit - topY));
        itemBounds.clear();

        int y = topY - scrollY;
        int maxItemW = Math.max(60, w - 16);
        for (int i = 0; i < items.size(); i++) {
            Item it = items.get(i);
            int ih = Math.max(18, it.hostPaint(g, 8, y, maxItemW, i == focusedIndex));
            itemBounds.add(new int[]{i, y, y + ih});
            y += ih + 4;
        }
        g.setClip(0, 0, w, h);
    }

    @Override
    public synchronized boolean hostKeyPressed(int keyCode) {
        if (super.hostKeyPressed(keyCode)) return true;
        if (items.isEmpty()) return false;
        int action = 0;
        if (keyCode == Canvas.KEY_UP_ARROW || keyCode == Canvas.KEY_NUM2) action = Canvas.UP;
        else if (keyCode == Canvas.KEY_DOWN_ARROW || keyCode == Canvas.KEY_NUM8) action = Canvas.DOWN;
        else if (keyCode == Canvas.KEY_FIRE || keyCode == Canvas.KEY_NUM5) action = Canvas.FIRE;

        if (action == Canvas.UP) {
            focusedIndex = Math.max(0, focusedIndex - 1);
            scrollY = Math.max(0, scrollY - 28);
            refreshIfVisible();
            return true;
        } else if (action == Canvas.DOWN) {
            focusedIndex = Math.min(items.size() - 1, focusedIndex + 1);
            if (focusedIndex > 3) scrollY += 20;
            refreshIfVisible();
            return true;
        } else if (action == Canvas.FIRE) {
            items.get(focusedIndex).hostActivate();
            refreshIfVisible();
            return true;
        }
        return false;
    }

    @Override
    public synchronized boolean hostPointerPressed(int x, int y) {
        if (super.hostPointerPressed(x, y)) return true;
        for (int[] b : itemBounds) {
            if (y >= b[1] && y <= b[2]) {
                focusedIndex = b[0];
                items.get(focusedIndex).hostActivate();
                refreshIfVisible();
                return true;
            }
        }
        return false;
    }
}
