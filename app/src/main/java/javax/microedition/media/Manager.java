// @version 1.0.0
package javax.microedition.media;

import java.io.InputStream;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.microedition.media.control.VolumeControl;

public class Manager {
    public static final String TONE_DEVICE_LOCATOR = "device://tone";
    public static final String MIDI_DEVICE_LOCATOR = "device://midi";

    private Manager() {}

    public static String[] getSupportedContentTypes(String protocol) {
        return new String[]{"audio/midi", "audio/x-wav", "audio/mpeg"};
    }

    public static String[] getSupportedProtocols(String contentType) {
        return new String[]{"device", "http"};
    }

    public static Player createPlayer(String locator) {
        return new StubPlayer("audio/midi");
    }

    public static Player createPlayer(InputStream stream, String type) {
        return new StubPlayer(type != null ? type : "audio/midi");
    }

    public static void playTone(int note, int duration, int volume) {}

    private static final class StubPlayer implements Player, VolumeControl {
        private final String contentType;
        private int state = UNREALIZED;
        private int volume = 80;
        private boolean muted = false;
        private final CopyOnWriteArrayList<PlayerListener> listeners = new CopyOnWriteArrayList<>();

        StubPlayer(String contentType) {
            this.contentType = contentType;
        }

        @Override public void realize() { if (state == UNREALIZED) state = REALIZED; }
        @Override public void prefetch() { realize(); if (state == REALIZED) state = PREFETCHED; }
        @Override public void start() {
            prefetch();
            state = STARTED;
            for (PlayerListener l : listeners) l.playerUpdate(this, PlayerListener.STARTED, 0L);
        }
        @Override public void stop() {
            if (state == STARTED) state = PREFETCHED;
            for (PlayerListener l : listeners) l.playerUpdate(this, PlayerListener.STOPPED, 0L);
        }
        @Override public void deallocate() { if (state != CLOSED) state = REALIZED; }
        @Override public void close() {
            state = CLOSED;
            for (PlayerListener l : listeners) l.playerUpdate(this, PlayerListener.CLOSED, null);
        }
        @Override public long setMediaTime(long now) { return now; }
        @Override public long getMediaTime() { return 0; }
        @Override public int getState() { return state; }
        @Override public long getDuration() { return TIME_UNKNOWN; }
        @Override public String getContentType() { return contentType; }
        @Override public void setLoopCount(int count) {}
        @Override public void addPlayerListener(PlayerListener playerListener) {
            if (playerListener != null) listeners.addIfAbsent(playerListener);
        }
        @Override public void removePlayerListener(PlayerListener playerListener) {
            listeners.remove(playerListener);
        }
        @Override public Control getControl(String controlType) {
            if (controlType != null && controlType.endsWith("VolumeControl")) return this;
            return null;
        }
        @Override public Control[] getControls() { return new Control[]{this}; }
        @Override public int setLevel(int level) { volume = Math.max(0, Math.min(100, level)); return volume; }
        @Override public int getLevel() { return volume; }
        @Override public void setMute(boolean mute) { muted = mute; }
        @Override public boolean isMuted() { return muted; }
    }
}
