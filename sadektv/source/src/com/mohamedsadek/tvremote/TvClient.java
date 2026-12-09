package com.mohamedsadek.tvremote;

/** One remote-control session with one TV. */
public abstract class TvClient {

    public static final String UP = "UP", DOWN = "DOWN", LEFT = "LEFT", RIGHT = "RIGHT",
        OK = "OK", BACK = "BACK", HOME = "HOME", MENU = "MENU", INFO = "INFO",
        VOLUP = "VOLUP", VOLDOWN = "VOLDOWN", MUTE = "MUTE",
        CHUP = "CHUP", CHDOWN = "CHDOWN", PLAY = "PLAY", PAUSE = "PAUSE",
        STOP = "STOP", REW = "REW", FF = "FF", POWER = "POWER";

    public interface Callback {
        /** Something worth showing on the phone, in Arabic. */
        void onStatus(String message);
        /** Paired and ready to take commands. */
        void onReady();
        /** Fatal for this session. */
        void onError(String message);
    }

    protected final Callback cb;

    protected TvClient(Callback cb) { this.cb = cb; }

    /** Starts connecting on a background thread; results arrive on the callback. */
    public abstract void connect();

    /** True when the phone should stream each keystroke instead of waiting for send. */
    public abstract boolean liveTyping();

    public abstract void button(String key);

    public abstract void insertText(String text);

    public abstract void deleteChars(int count);

    public abstract void enter();

    public abstract void close();
}
