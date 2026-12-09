package com.mohamedsadek.tvremote;

import java.util.Map;

/** Samsung Tizen TV over the local network: port 8001 remote-control channel. */
public class SamsungTv extends TvClient {

    private final String host;
    private final int port;
    private final Store store;
    private String token;
    private Ws ws;
    private volatile boolean ready;
    private Thread keepAlive;
    private final java.util.concurrent.ExecutorService queue =
            java.util.concurrent.Executors.newSingleThreadExecutor();

    public SamsungTv(String host, int port, Store store, Callback cb) {
        super(cb);
        this.host = host;
        this.port = port > 0 ? port : 8001;
        this.store = store;
        this.token = (store == null) ? null : store.get("samsung-token");
    }

    public boolean liveTyping() { return false; }

    public void connect() {
        Thread t = new Thread(new Runnable() {
            public void run() { doConnect(); }
        }, "ss-connect");
        t.setDaemon(true);
        t.start();
    }

    private void doConnect() {
        try {
            cb.onStatus("بيفتح اتصال بالتليفزيون...");
            String name = B64.encode("Instinct Remote".getBytes("UTF-8"));
            String url = "ws://" + host + ":" + port
                    + "/api/v2/channels/samsung.remote.control?name=" + name;
            if (token != null && token.length() > 0) url = url + "&token=" + token;
            ws = Ws.connect(url, new Ws.Listener() {
                public void onText(String text) { onMessage(text); }
                public void onFailure(Exception e) {
                    if (!ready) cb.onError("الاتصال قفل: " + e.getMessage());
                }
                public void onClosed(String reason) {
                    ready = false;
                    cb.onStatus("الاتصال بالتليفزيون قفل");
                }
            }, 6000);
            cb.onStatus("لو التليفزيون طلب موافقة، اقبلها بالريموت");
            startKeepAlive();
            watchdog(45);
        } catch (Exception e) {
            cb.onError("مش قادر أوصل للتليفزيون على " + host + " (" + e.getMessage() + ")");
        }
    }

    private void watchdog(final int seconds) {
        Thread t = new Thread(new Runnable() {
            public void run() {
                try { Thread.sleep(seconds * 1000L); } catch (InterruptedException ignored) { return; }
                if (!ready) {
                    cb.onError("التليفزيون ماردش. اتأكد إنك قبلت طلب الاتصال على الشاشة، "
                            + "وإن الموبايل والتليفزيون على نفس شبكة الواي فاي.");
                }
            }
        }, "ss-watchdog");
        t.setDaemon(true);
        t.start();
    }

    private void startKeepAlive() {
        keepAlive = new Thread(new Runnable() {
            public void run() {
                try {
                    while (ws != null && ws.isOpen()) {
                        Thread.sleep(25000);
                        if (ws != null && ws.isOpen()) ws.ping();
                    }
                } catch (Exception ignored) { }
            }
        }, "ss-keepalive");
        keepAlive.setDaemon(true);
        keepAlive.start();
    }

    private void onMessage(String text) {
        Map<String, Object> m = Json.obj(Json.parse(text));
        if (m == null) return;
        String event = Json.getStr(m, "event");
        Map<String, Object> data = Json.getObj(m, "data");
        if ("ms.channel.connect".equals(event)) {
            String t = Json.getStr(data, "token");
            if (t != null && t.length() > 0) {
                token = t;
                if (store != null) store.put("samsung-token", t);
            }
            if (!ready) {
                ready = true;
                cb.onReady();
            }
        } else if ("ms.channel.unauthorized".equals(event)) {
            cb.onError("التليفزيون رفض الاتصال. من الريموت: الإعدادات > عام > قائمة الأجهزة الخارجية > "
                    + "إدارة الأجهزة، وامسح الجهاز القديم وجرب تاني");
        } else if ("ms.error".equals(event)) {
            cb.onError("التليفزيون رجّع خطأ: " + Json.getStr(m, "error"));
        }
    }

    private void send(String json) {
        try {
            if (ws == null || !ws.isOpen()) {
                cb.onStatus("مفيش اتصال بالتليفزيون");
                return;
            }
            ws.send(json);
        } catch (Exception e) {
            cb.onStatus("الأمر مابعتش: " + e.getMessage());
        }
    }

    private void key(String keyName) {
        send("{\"method\":\"ms.remote.control\",\"params\":{\"Cmd\":\"Click\",\"DataOfCmd\":"
                + Json.quote(keyName) + ",\"Option\":\"false\",\"TypeOfRemote\":\"SendRemoteKey\"}}");
    }

    private void post(Runnable r) {
        try {
            queue.execute(r);
        } catch (Exception e) {
            cb.onStatus("الأمر ماتنفذش: " + e.getMessage());
        }
    }

    public void button(final String key) {
        post(new Runnable() {
            public void run() {
                String k = samsungKey(key);
                if (k != null) key(k);
            }
        });
    }

    private String samsungKey(String key) {
        if (TvClient.OK.equals(key)) return "KEY_ENTER";
        if (TvClient.UP.equals(key)) return "KEY_UP";
        if (TvClient.DOWN.equals(key)) return "KEY_DOWN";
        if (TvClient.LEFT.equals(key)) return "KEY_LEFT";
        if (TvClient.RIGHT.equals(key)) return "KEY_RIGHT";
        if (TvClient.BACK.equals(key)) return "KEY_RETURN";
        if (TvClient.HOME.equals(key)) return "KEY_HOME";
        if (TvClient.MENU.equals(key)) return "KEY_MENU";
        if (TvClient.INFO.equals(key)) return "KEY_INFO";
        if (TvClient.VOLUP.equals(key)) return "KEY_VOLUP";
        if (TvClient.VOLDOWN.equals(key)) return "KEY_VOLDOWN";
        if (TvClient.MUTE.equals(key)) return "KEY_MUTE";
        if (TvClient.CHUP.equals(key)) return "KEY_CHUP";
        if (TvClient.CHDOWN.equals(key)) return "KEY_CHDOWN";
        if (TvClient.PLAY.equals(key)) return "KEY_PLAY";
        if (TvClient.PAUSE.equals(key)) return "KEY_PAUSE";
        if (TvClient.STOP.equals(key)) return "KEY_STOP";
        if (TvClient.REW.equals(key)) return "KEY_REWIND";
        if (TvClient.FF.equals(key)) return "KEY_FF";
        if (TvClient.POWER.equals(key)) return "KEY_POWER";
        return null;
    }

    public void insertText(final String text) {
        if (text == null || text.length() == 0) return;
        post(new Runnable() {
            public void run() {
                try {
                    String encoded = B64.encode(text.getBytes("UTF-8"));
                    send("{\"method\":\"ms.remote.control\",\"params\":{\"Cmd\":"
                            + Json.quote(encoded)
                            + ",\"DataOfCmd\":\"base64\",\"TypeOfRemote\":\"SendInputString\"}}");
                } catch (Exception e) {
                    cb.onStatus("النص مابعتش: " + e.getMessage());
                }
            }
        });
    }

    public void deleteChars(final int count) {
        post(new Runnable() {
            public void run() {
                for (int i = 0; i < count && i < 50; i++) key("KEY_BACK");
            }
        });
    }

    public void enter() {
        post(new Runnable() {
            public void run() { key("KEY_ENTER"); }
        });
    }

    public void close() {
        ready = false;
        try { queue.shutdownNow(); } catch (Exception ignored) { }
        try { if (ws != null) ws.close(); } catch (Exception ignored) { }
        ws = null;
    }
}
