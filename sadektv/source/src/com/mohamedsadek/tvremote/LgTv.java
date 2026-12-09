package com.mohamedsadek.tvremote;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * LG webOS TV over the local network: port 3000 registration, then a pointer socket for keys.
 *
 * Two things fixed here after the 1.0 report ("it connects but the buttons do nothing"):
 *  1. The pointer socket speaks a line protocol, not JSON: "type:button\nname:ENTER\n\n".
 *     1.0 sent {"type":"button","name":"ENTER"} and webOS ignored every frame silently, which is
 *     why the app said "connected" and the TV never moved. Reference implementations that work on
 *     real hardware: PyWebOSTV controls.py (exec_mouse_command) and lgtv2 index.js
 *     (SpecializedSocket.send), both build "key:value" lines terminated by a blank line.
 *  2. Every step now reports what actually happened through TvLog, and the pointer socket is
 *     reopened on demand instead of leaving a dead remote on screen.
 */
public class LgTv extends TvClient {

    private static final String SIG = "eyJhbGdvcml0aG0iOiJSU0EtU0hBMjU2Iiwia2V5SWQiOiJ0ZXN0LXNpZ25pbmctY2VydCIsInNpZ25hdHVyZVZlcnNpb24iOjF9.hrVRgjCwXVvE2OOSpDZ58hR+59aFNwYDyjQgKk3auukd7pcegmE2CzPCa0bJ0ZsRAcKkCTJrWo5iDzNhMBWRyaMOv5zWSrthlf7G128qvIlpMT0YNY+n/FaOHE73uLrS/g7swl3/qH/BGFG2Hu4RlL48eb3lLKqTt2xKHdCs6Cd4RMfJPYnzgvI4BNrFUKsjkcu+WD4OO2A27Pq1n50cMchmcaXadJhGrOqH5YmHdOCj5NSHzJYrsW0HPlpuAx/ECMeIZYDh6RMqaFM2DXzdKX9NmmyqzJ3o/0lkk/N97gfVRLW5hA29yeAwaCViZNCP8iC9aO0q9fQojoa7NQnAtw==";

    private static final String[] PERMS = {
        "LAUNCH", "LAUNCH_WEBAPP", "APP_TO_APP", "CLOSE", "TEST_OPEN", "TEST_PROTECTED",
        "CONTROL_AUDIO", "CONTROL_DISPLAY", "CONTROL_INPUT_JOYSTICK",
        "CONTROL_INPUT_MEDIA_RECORDING", "CONTROL_INPUT_MEDIA_PLAYBACK", "CONTROL_INPUT_TV",
        "CONTROL_POWER", "READ_APP_STATUS", "READ_CURRENT_CHANNEL", "READ_INPUT_DEVICE_LIST",
        "READ_NETWORK_STATE", "READ_RUNNING_APPS", "READ_TV_CHANNEL_LIST",
        "WRITE_NOTIFICATION_TOAST", "READ_POWER_STATE", "READ_COUNTRY_INFO", "READ_SETTINGS",
        "CONTROL_TV_SCREEN", "CONTROL_TV_STANBY", "CONTROL_FAVORITE_GROUP",
        "CONTROL_USER_INFO", "CHECK_BLUETOOTH_DEVICE", "CONTROL_BLUETOOTH",
        "CONTROL_TIMER_INFO", "STB_INTERNAL_CONNECTION", "CONTROL_RECORDING",
        "READ_RECORDING_STATE", "WRITE_RECORDING_LIST", "READ_RECORDING_LIST",
        "READ_RECORDING_SCHEDULE", "WRITE_RECORDING_SCHEDULE", "READ_STORAGE_DEVICE_LIST",
        "READ_TV_PROGRAM_INFO", "CONTROL_BOX_CHANNEL", "READ_TV_ACR_AUTH_TOKEN",
        "READ_TV_CONTENT_STATE", "READ_TV_CURRENT_TIME", "ADD_LAUNCHER_CHANNEL",
        "SET_CHANNEL_SKIP", "RELEASE_CHANNEL_SKIP", "CONTROL_CHANNEL_BLOCK",
        "DELETE_SELECT_CHANNEL", "CONTROL_CHANNEL_GROUP", "SCAN_TV_CHANNELS",
        "CONTROL_TV_POWER", "CONTROL_WOL"
    };

    // These two names are part of the object the registration signature was computed over,
    // so they have to be sent exactly like the reference client sends them.
    private static final String KO_KR = "리모컨 앱";
    private static final String ZXX_XX = "ЛГ Rэмotэ AПП";

    private static final String[] SIGNED_PERMS = {
        "TEST_SECURE", "CONTROL_INPUT_TEXT", "CONTROL_MOUSE_AND_KEYBOARD",
        "READ_INSTALLED_APPS", "READ_LGE_SDX", "READ_NOTIFICATIONS", "SEARCH",
        "WRITE_SETTINGS", "WRITE_NOTIFICATION_ALERT", "CONTROL_POWER",
        "READ_CURRENT_CHANNEL", "READ_RUNNING_APPS", "READ_UPDATE_INFO",
        "UPDATE_FROM_REMOTE_APP", "READ_LGE_TV_INPUT_EVENTS", "READ_TV_CURRENT_TIME"
    };

    /** Called for every response the TV sends to one of our ssap:// requests. */
    public interface RespListener {
        void onResponse(String uri, Map<String, Object> payload);
    }

    private final String host;
    private final int port;
    private final Store store;
    private final AtomicInteger ids = new AtomicInteger(1);
    private final Map<String, String> pending =
            Collections.synchronizedMap(new LinkedHashMap<String, String>());
    private String clientKey;
    private Ws main;
    private volatile Ws pointer;
    private volatile boolean ready;
    private volatile boolean prompted;
    private volatile boolean registered;
    private volatile String lastRaw = "";
    private volatile String lastDetail = "";
    private int registerAttempts;
    private int pointerRetries;
    /**
     * webOS firmware 43.00.92+ blacklisted the long-published "LG Remote App" signed manifest: the
     * TV still shows the prompt and still issues a client-key, but then refuses the pointer-input
     * socket with 401/403, which a user sees as "paired, then an error, then dead buttons".
     * The signature-free generic manifest is what lgtv2 2.0.2+, aiowebostv 0.9.2+ and
     * lgtv-companion use now; the same on-screen prompt grants it the full permission set.
     * Start there, and fall back to the signed manifest if the TV refuses it.
     */
    private volatile boolean unsignedManifest = true;
    private Thread keepAlive;
    private TvLog log;
    private RespListener respListener;
    private CountDownLatch ptrLatch;
    private final ExecutorService queue = Executors.newSingleThreadExecutor();

    public LgTv(String host, int port, Store store, Callback cb) {
        super(cb);
        this.host = host;
        this.port = port > 0 ? port : 3000;
        this.store = store;
        this.clientKey = (store == null) ? null : store.get(storeKey());
    }

    public void setLog(TvLog l) { this.log = l; }

    public void setRespListener(RespListener l) { this.respListener = l; }

    public boolean isReady() { return ready; }

    public boolean isPrompted() { return prompted; }

    /** The last frame the TV sent, verbatim, for the screen when something fails. */
    public String lastRaw() { return lastRaw; }

    /** The last error the TV gave, in the TV's own words. */
    public String lastDetail() { return lastDetail; }

    private String storeKey() {
        return unsignedManifest ? "lg-client-key-unsigned" : "lg-client-key";
    }

    private void trace(String line) {
        TvLog l = log;
        if (l != null) l.log(line);
    }

    public boolean liveTyping() { return true; }

    public void connect() {
        Thread t = new Thread(new Runnable() {
            public void run() { doConnect(); }
        }, "lg-connect");
        t.setDaemon(true);
        t.start();
    }

    private void doConnect() {
        try {
            cb.onStatus("بيفتح اتصال بالتليفزيون...");
            trace("فتح ws://" + host + ":" + port + "/");
            main = Ws.connect("ws://" + host + ":" + port + "/", new Ws.Listener() {
                public void onText(String text) { onMainMessage(text); }
                public void onFailure(Exception e) {
                    trace("سوكيت الاتصال فشل: " + e.getMessage());
                    if (!ready) cb.onError("الاتصال قفل: " + e.getMessage());
                }
                public void onClosed(String reason) {
                    ready = false;
                    trace("سوكيت الاتصال اتقفل: " + reason);
                    cb.onStatus("الاتصال بالتليفزيون قفل");
                }
            }, 6000);
            trace("سوكيت الاتصال اتفتح");
            sendRegister();
            startKeepAlive();
            watchdog(70);
        } catch (Exception e) {
            trace("مش قادر أفتح السوكيت: " + e.getMessage());
            cb.onError("مش قادر أوصل للتليفزيون على " + host + " (" + e.getMessage() + ")");
        }
    }

    private void watchdog(final int seconds) {
        Thread t = new Thread(new Runnable() {
            public void run() {
                try { Thread.sleep(seconds * 1000L); } catch (InterruptedException ignored) { return; }
                if (!ready) {
                    trace("بعد " + seconds + " ثانية لسه مش جاهز (استلمنا registered؟ " + prompted + ")");
                    cb.onError("التليفزيون ماردش. اتأكد إنك قبلت طلب الاتصال على الشاشة، "
                            + "وإن الموبايل والتليفزيون على نفس شبكة الواي فاي.");
                }
            }
        }, "lg-watchdog");
        t.setDaemon(true);
        t.start();
    }

    private void startKeepAlive() {
        keepAlive = new Thread(new Runnable() {
            public void run() {
                try {
                    while (main != null && main.isOpen()) {
                        Thread.sleep(25000);
                        if (main != null && main.isOpen()) main.ping();
                    }
                } catch (Exception ignored) { }
            }
        }, "lg-keepalive");
        keepAlive.setDaemon(true);
        keepAlive.start();
    }

    private String registerPayload() {
        StringBuilder p = new StringBuilder(1024);
        p.append("{\"forcePairing\":").append(registerAttempts > 0)
         .append(",\"pairingType\":\"PROMPT\"");
        if (clientKey != null && clientKey.length() > 0) {
            p.append(",\"client-key\":").append(Json.quote(clientKey));
        }
        p.append(",\"manifest\":{\"appVersion\":")
         .append(unsignedManifest ? "\"1.0\"" : "\"1.1\"")
         .append(",\"manifestVersion\":1,\"permissions\":[");
        for (int i = 0; i < PERMS.length; i++) {
            if (i > 0) p.append(',');
            p.append(Json.quote(PERMS[i]));
        }
        if (unsignedManifest) {
            // the input service checks exactly these two before it hands out the pointer socket
            p.append(",\"CONTROL_INPUT_TEXT\",\"CONTROL_MOUSE_AND_KEYBOARD\"");
        }
        p.append(']');
        if (!unsignedManifest) {
            p.append(",\"signatures\":[{\"signature\":\"").append(SIG)
             .append("\",\"signatureVersion\":1}],");
            p.append("\"signed\":{\"appId\":\"com.lge.test\",\"created\":\"20140509\",");
            p.append("\"localizedAppNames\":{\"\":\"LG Remote App\",\"ko-KR\":")
             .append(Json.quote(KO_KR)).append(",\"zxx-XX\":")
             .append(Json.quote(ZXX_XX)).append("},");
            p.append("\"localizedVendorNames\":{\"\":\"LG Electronics\"},\"permissions\":[");
            for (int i = 0; i < SIGNED_PERMS.length; i++) {
                if (i > 0) p.append(',');
                p.append(Json.quote(SIGNED_PERMS[i]));
            }
            p.append("],\"serial\":\"2f930e2d2cfe083771f68e4fe7bb07\",\"vendorId\":\"com.lge\"}");
        }
        p.append("}}");
        return p.toString();
    }

    private void sendRegister() throws Exception {
        String msg = "{\"type\":\"register\",\"id\":\"register_" + System.currentTimeMillis()
                + "\",\"payload\":" + registerPayload() + "}";
        main.send(msg);
        trace("=> register، مانيفست " + (unsignedManifest ? "من غير توقيع" : "موقّع")
                + "، client-key "
                + (clientKey != null && clientKey.length() > 0 ? "قديم موجود" : "مفيش"));
        cb.onStatus("لو التليفزيون طلب موافقة، اقبلها بالريموت");
    }

    private void onMainMessage(String text) {
        lastRaw = text;
        trace("<= " + shorten(text, 300));
        Map<String, Object> m = Json.obj(Json.parse(text));
        if (m == null) {
            trace("!! رد مش JSON، اتجاهل");
            return;
        }
        String type = Json.getStr(m, "type");
        String id = Json.getStr(m, "id");
        Map<String, Object> payload = Json.getObj(m, "payload");

        if ("registered".equals(type)) {
            prompted = true;
            registered = true;
            registerAttempts = 0;
            String key = Json.getStr(payload, "client-key");
            if (key != null && key.length() > 0) {
                clientKey = key;
                if (store != null) store.put(storeKey(), key);
                trace("تم التسجيل، client-key اترجع واستخبى (" + shorten(key, 8) + "…)");
            } else {
                trace("تم التسجيل من غير client-key");
            }
            cb.onStatus("اتصل. بيفتح قناة الأزرار...");
            requestPointer();
            return;
        }

        if ("error".equals(type)) {
            // webOS puts the real text at the top level of the frame ("error"), not in
            // payload.errorText, which is why 1.0/1.1 could only ever say "unknown error".
            String top = Json.getStr(m, "error");
            String errText = Json.getStr(payload, "errorText");
            String errCode = Json.getStr(payload, "errorCode");
            String detail = (top != null && top.length() > 0) ? top
                    : ((errText != null && errText.length() > 0) ? errText : errCode);
            String uri = (id == null) ? null : pending.remove(id);
            String lower = (detail == null) ? "" : detail.toLowerCase(java.util.Locale.US);
            boolean permissionProblem = lower.contains("blacklist") || lower.contains("403")
                    || lower.contains("401") || lower.contains("permission");
            lastDetail = "error=" + (detail == null ? "(مفيش نص)" : detail)
                    + " | uri=" + (uri == null ? "?" : uri)
                    + " | manifest=" + (unsignedManifest ? "unsigned" : "signed");
            trace("!! error: " + lastDetail + " | " + shorten(text, 200));

            if (!registered && registerAttempts < 2) {
                registerAttempts++;
                unsignedManifest = !unsignedManifest;
                clientKey = null;
                if (store != null) store.put(storeKey(), "");
                trace("التسجيل اترفض، محاولة تانية (" + registerAttempts + ") بمانيفست "
                        + (unsignedManifest ? "من غير توقيع" : "موقّع"));
                try { sendRegister(); } catch (Exception e) { trace("فشل إعادة التسجيل: " + e.getMessage()); }
                return;
            }
            if (uri != null && uri.contains("getPointerInputSocket")) {
                if (permissionProblem && pointerRetries < 2) {
                    pointerRetries++;
                    registered = false;
                    registerAttempts = 1;
                    clientKey = null;
                    if (store != null) store.put(storeKey(), "");
                    trace("قناة الأزرار اترفضت بصلاحيات ناقصة، بعيد التسجيل من أول وجديد ("
                            + pointerRetries + ")");
                    try { sendRegister(); } catch (Exception e) { trace("فشل إعادة التسجيل: " + e.getMessage()); }
                    return;
                }
                if (pointerRetries < 1) {
                    pointerRetries++;
                    trace("طلب قناة الأزرار اترفض، محاولة تانية");
                    requestPointer();
                    return;
                }
            }
            cb.onError("التليفزيون رفض: " + (detail == null ? "خطأ غير معروف" : detail));
            return;
        }

        if (payload != null) {
            // socketPath first: a response can also carry pairingType, and 1.0 lost the path that way.
            String socketPath = Json.getStr(payload, "socketPath");
            if (socketPath != null && socketPath.length() > 0) {
                openPointer(socketPath);
                return;
            }
            String pairing = Json.getStr(payload, "pairingType");
            if ("PROMPT".equals(pairing)) {
                prompted = true;
                trace("التليفزيون بيطلب موافقة (PROMPT) - لازم تقبلها بالريموت");
                cb.onStatus("اقبل طلب الاتصال على شاشة التليفزيون");
                return;
            }
            if (payload.containsKey("returnValue")) {
                String uri = (id == null) ? null : pending.remove(id);
                boolean ok = Json.getBool(payload, "returnValue");
                String err = Json.getStr(payload, "errorText");
                trace("<= رد على " + (uri == null ? "طلب" : uri) + ": returnValue=" + ok
                        + (err != null ? " errorText=" + err : ""));
                RespListener rl = respListener;
                if (rl != null) rl.onResponse(uri, payload);
                if (!ok) cb.onStatus("التليفزيون: " + (err == null ? "رفض الأمر" : err));
            }
        }
    }

    private static String shorten(String s, int n) {
        if (s == null) return "";
        return s.length() <= n ? s : s.substring(0, n) + "…";
    }

    /** Ask the TV for the pointer socket, and open it when the path comes back. */
    public void requestPointer() {
        try {
            if (main == null || !main.isOpen()) {
                trace("مش هينفع أطلب قناة الأزرار: سوكيت الاتصال مش مفتوح");
                return;
            }
            String id = "ptr_" + ids.incrementAndGet();
            pending.put(id, "getPointerInputSocket");
            String msg = "{\"type\":\"request\",\"id\":" + Json.quote(id) + ",\"uri\":"
                    + Json.quote("ssap://com.webos.service.networkinput/getPointerInputSocket") + "}";
            main.send(msg);
            trace("=> طلب getPointerInputSocket (" + id + ")");
        } catch (Exception e) {
            trace("فشل طلب قناة الأزرار: " + e.getMessage());
            cb.onError("مش قادر أطلب قناة الأزرار: " + e.getMessage());
        }
    }

    private void openPointer(String socketPath) {
        trace("socketPath = " + socketPath);
        try {
            pointer = Ws.connect(socketPath, new Ws.Listener() {
                public void onText(String text) { trace("pointer <= " + shorten(text, 200)); }
                public void onFailure(Exception e) { trace("pointer فشل: " + e.getMessage()); }
                public void onClosed(String reason) {
                    pointer = null;
                    ready = false;
                    trace("pointer اتقفل: " + reason);
                    cb.onStatus("قناة الأزرار اتقفلت، هحاول أفتحها تاني");
                }
            }, 6000);
            ready = true;
            pointerRetries = 0;
            trace("pointer اتفتح - جاهز للأزرار");
            cb.onReady();
        } catch (Exception e) {
            trace("!! فشل فتح pointer: " + e.getMessage());
            cb.onError("التليفزيون رفض قناة الأزرار (" + e.getMessage() + ")");
        } finally {
            CountDownLatch l = ptrLatch;
            if (l != null) l.countDown();
        }
    }

    /** Called from the command thread: blocks until the pointer socket is open again (or gives up). */
    private boolean reopenPointer() {
        synchronized (pending) {
            Ws p = pointer;
            if (p != null && p.isOpen()) return true;
            trace("قناة الأزرار مقفولة، بطلبها تاني قبل الأمر");
            CountDownLatch l = new CountDownLatch(1);
            ptrLatch = l;
            requestPointer();
            try { l.await(5, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
            ptrLatch = null;
            p = pointer;
            return p != null && p.isOpen();
        }
    }

    public void requestUri(String uri) {
        request(uri, null);
    }

    public void request(String uri, String payloadJson) {
        try {
            if (main == null || !main.isOpen()) {
                trace("مفيش اتصال بالتليفزيون، الأمر اتلغى: " + uri);
                cb.onStatus("مفيش اتصال بالتليفزيون");
                return;
            }
            String id = "cmd_" + ids.incrementAndGet();
            pending.put(id, uri);
            StringBuilder sb = new StringBuilder();
            sb.append("{\"type\":\"request\",\"id\":").append(Json.quote(id))
              .append(",\"uri\":").append(Json.quote(uri));
            if (payloadJson != null) sb.append(",\"payload\":").append(payloadJson);
            sb.append('}');
            main.send(sb.toString());
            trace("=> " + uri);
        } catch (Exception e) {
            trace("فشل إرسال الأمر: " + e.getMessage());
            cb.onStatus("مش قادر أبعت الأمر: " + e.getMessage());
        }
    }

    /** Commands leave the UI thread and keep their order. */
    private void post(Runnable r) {
        try {
            queue.execute(r);
        } catch (Exception e) {
            cb.onStatus("الأمر ماتنفذش: " + e.getMessage());
        }
    }

    public void button(final String key) {
        post(new Runnable() {
            public void run() { buttonNow(key); }
        });
    }

    private void buttonNow(String key) {
        if (TvClient.POWER.equals(key)) {
            request("ssap://system/turnOff", null);
            return;
        }
        String name = pointerName(key);
        if (name == null) {
            trace("مفيش مقابل للزرار: " + key);
            return;
        }
        Ws p = pointer;
        if (p == null || !p.isOpen()) {
            if (!reopenPointer()) {
                trace("!! الأمر " + name + " مابعتش: قناة الأزرار مقفولة");
                cb.onStatus("قناة الأزرار مش مفتوحة، اضغط تاني بعد ثانية");
                return;
            }
            p = pointer;
        }
        try {
            p.send(buttonFrame(name));
            trace("=> button " + name + " (سطر: type:button/name:" + name + ")");
        } catch (Exception e) {
            trace("!! الأمر " + name + " مابعتش: " + e.getMessage());
            cb.onStatus("الأمر مابعتش: " + e.getMessage());
        }
    }

    /** webOS pointer socket format: key:value lines, one per line, terminated by a blank line. */
    static String buttonFrame(String name) {
        return "type:button\nname:" + name + "\n\n";
    }

    /**
     * Only for the A/B test on real hardware: the JSON form 1.0 used. Kept so the diagnostic can
     * show whether a TV happens to accept both forms.
     */
    public void buttonJson(final String key) {
        post(new Runnable() {
            public void run() {
                String name = pointerName(key);
                Ws p = pointer;
                if (name == null || p == null || !p.isOpen()) {
                    trace("!! تجربة JSON مابعتتش (قناة الأزرار مقفولة)");
                    return;
                }
                try {
                    p.send("{\"type\":\"button\",\"name\":\"" + name + "\"}");
                    trace("=> button " + name + " (صيغة JSON، للتجربة)");
                } catch (Exception e) {
                    trace("!! فشل: " + e.getMessage());
                }
            }
        });
    }

    private String pointerName(String key) {
        if (TvClient.OK.equals(key)) return "ENTER";
        if (TvClient.UP.equals(key)) return "UP";
        if (TvClient.DOWN.equals(key)) return "DOWN";
        if (TvClient.LEFT.equals(key)) return "LEFT";
        if (TvClient.RIGHT.equals(key)) return "RIGHT";
        if (TvClient.BACK.equals(key)) return "BACK";
        if (TvClient.HOME.equals(key)) return "HOME";
        if (TvClient.MENU.equals(key)) return "MENU";
        if (TvClient.INFO.equals(key)) return "INFO";
        if (TvClient.VOLUP.equals(key)) return "VOLUMEUP";
        if (TvClient.VOLDOWN.equals(key)) return "VOLUMEDOWN";
        if (TvClient.MUTE.equals(key)) return "MUTE";
        if (TvClient.CHUP.equals(key)) return "CHANNELUP";
        if (TvClient.CHDOWN.equals(key)) return "CHANNELDOWN";
        if (TvClient.PLAY.equals(key)) return "PLAY";
        if (TvClient.PAUSE.equals(key)) return "PAUSE";
        if (TvClient.STOP.equals(key)) return "STOP";
        if (TvClient.REW.equals(key)) return "REWIND";
        if (TvClient.FF.equals(key)) return "FASTFORWARD";
        return null;
    }

    public void insertText(final String text) {
        if (text == null || text.length() == 0) return;
        post(new Runnable() {
            public void run() {
                request("ssap://com.webos.service.ime/insertText",
                        "{\"text\":" + Json.quote(text) + ",\"replace\":0}");
            }
        });
    }

    public void deleteChars(final int count) {
        if (count <= 0) return;
        post(new Runnable() {
            public void run() {
                request("ssap://com.webos.service.ime/deleteCharacters",
                        "{\"count\":" + count + "}");
            }
        });
    }

    public void enter() {
        post(new Runnable() {
            public void run() {
                request("ssap://com.webos.service.ime/sendEnterKey", "{}");
            }
        });
    }

    public void close() {
        ready = false;
        try { queue.shutdownNow(); } catch (Exception ignored) { }
        try { if (pointer != null) pointer.close(); } catch (Exception ignored) { }
        try { if (main != null) main.close(); } catch (Exception ignored) { }
        pointer = null;
        main = null;
    }
}
