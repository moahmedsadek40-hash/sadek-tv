package com.mohamedsadek.tvremote;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Desktop driver: runs the real client classes against a simulated TV. */
public class TestClient {

    public static void main(String[] args) throws Exception {
        final String mode = args[0];
        String host = args[1];
        int port = Integer.parseInt(args[2]);
        final CountDownLatch ready = new CountDownLatch(1);
        final CountDownLatch failed = new CountDownLatch(1);

        TvClient.Callback cb = new TvClient.Callback() {
            public void onStatus(String m) { System.out.println("STATUS " + m); }
            public void onReady() { System.out.println("READY"); ready.countDown(); }
            public void onError(String m) { System.out.println("ERROR " + m); failed.countDown(); }
        };

        Store store = new Store() {
            private String v;
            public String get(String k) { return v; }
            public void put(String k, String value) { v = value; System.out.println("STORED " + k + "=" + value); }
        };

        TvClient tv = mode.equals("lg")
                ? new LgTv(host, port, store, cb)
                : new SamsungTv(host, port, store, cb);

        tv.connect();
        if (!ready.await(15, TimeUnit.SECONDS)) {
            if (failed.getCount() == 0) { System.out.println("RESULT error-path"); System.exit(0); }
            System.out.println("TIMEOUT");
            System.exit(2);
        }
        Thread.sleep(200);
        tv.button(TvClient.UP); Thread.sleep(80);
        tv.button(TvClient.DOWN); Thread.sleep(80);
        tv.button(TvClient.LEFT); Thread.sleep(80);
        tv.button(TvClient.RIGHT); Thread.sleep(80);
        tv.button(TvClient.OK); Thread.sleep(80);
        tv.button(TvClient.BACK); Thread.sleep(80);
        tv.button(TvClient.HOME); Thread.sleep(80);
        tv.button(TvClient.MENU); Thread.sleep(80);
        tv.button(TvClient.INFO); Thread.sleep(80);
        tv.button(TvClient.VOLUP); Thread.sleep(80);
        tv.button(TvClient.VOLDOWN); Thread.sleep(80);
        tv.button(TvClient.MUTE); Thread.sleep(80);
        tv.button(TvClient.CHUP); Thread.sleep(80);
        tv.button(TvClient.CHDOWN); Thread.sleep(80);
        tv.button(TvClient.PLAY); Thread.sleep(80);
        tv.button(TvClient.PAUSE); Thread.sleep(80);
        tv.button(TvClient.STOP); Thread.sleep(80);
        tv.button(TvClient.REW); Thread.sleep(80);
        tv.button(TvClient.FF); Thread.sleep(80);
        tv.insertText("مرحبا"); Thread.sleep(120);
        tv.deleteChars(2); Thread.sleep(120);
        tv.enter(); Thread.sleep(120);
        tv.button(TvClient.POWER); Thread.sleep(150);
        System.out.println("DONE");
        tv.close();
        Thread.sleep(150);
        System.exit(0);
    }
}
