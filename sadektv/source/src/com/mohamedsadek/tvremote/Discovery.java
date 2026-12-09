package com.mohamedsadek.tvremote;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Finds LG and Samsung TVs on the same network: SSDP M-SEARCH to collect addresses,
 * then a quick port probe (LG answers on 3000, Samsung on 8001) to tell them apart.
 */
public final class Discovery {

    public static final String BRAND_LG = "LG";
    public static final String BRAND_SAMSUNG = "Samsung";
    public static final String BRAND_UNKNOWN = "TV";

    public static class Device {
        public String host = "";
        public String brand = BRAND_UNKNOWN;
        public String name = "";
        public String label() {
            String b = BRAND_LG.equals(brand) ? "LG" : (BRAND_SAMSUNG.equals(brand) ? "Samsung" : "تليفزيون");
            return b + " - " + host;
        }
    }

    private Discovery() { }

    public static List<Device> scan(int totalMs) {
        Map<String, String> found = ssdp(totalMs);
        List<Device> out = probeAll(found.keySet());
        if (out.isEmpty()) {
            int tried = 0;
            for (Map.Entry<String, String> e : found.entrySet()) {
                if (tried++ >= 4) break;
                Device d = new Device();
                d.host = e.getKey();
                classify(d, fetch(e.getValue(), 1500));
                if (!BRAND_UNKNOWN.equals(d.brand)) out.add(d);
            }
        }
        if (out.isEmpty()) {
            out = probeAll(arpHosts());
        }
        return out;
    }

    /** Works out brand and name for one address, for the manual-IP path. */
    public static Device identify(String host) {
        Device d = new Device();
        d.host = host;
        String brand = probeBrand(host);
        if (brand != null) d.brand = brand;
        return d;
    }

    private static Map<String, String> ssdp(int totalMs) {
        Map<String, String> locationByHost = new LinkedHashMap<String, String>();
        DatagramSocket sock = null;
        try {
            sock = new DatagramSocket();
            sock.setSoTimeout(800);
            String[] searches = {
                "urn:schemas-upnp-org:device:MediaRenderer:1",
                "urn:samsung.com:device:RemoteControlReceiver:1",
                "ssdp:all"
            };
            for (int round = 0; round < 2; round++) {
                for (String st : searches) {
                    byte[] req = mSearch(st).getBytes("UTF-8");
                    try {
                        sock.send(new DatagramPacket(req, req.length,
                                InetAddress.getByName("239.255.255.250"), 1900));
                    } catch (Exception ignored) { }
                }
                long until = System.currentTimeMillis() + Math.max(600, totalMs / 2);
                while (System.currentTimeMillis() < until && locationByHost.size() < 24) {
                    byte[] buf = new byte[4096];
                    DatagramPacket p = new DatagramPacket(buf, buf.length);
                    try {
                        sock.receive(p);
                    } catch (Exception e) {
                        continue;
                    }
                    String resp = new String(p.getData(), 0, p.getLength(), "UTF-8");
                    String loc = header(resp, "location");
                    if (loc == null) continue;
                    String host = hostOf(loc);
                    if (host == null || host.length() == 0) continue;
                    if (!locationByHost.containsKey(host)) locationByHost.put(host, loc);
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (sock != null) sock.close();
        }
        return locationByHost;
    }

    private static List<Device> probeAll(Collection<String> hosts) {
        final List<Device> out = Collections.synchronizedList(new ArrayList<Device>());
        List<Thread> threads = new ArrayList<Thread>();
        int n = 0;
        for (final String h : hosts) {
            if (n++ >= 24) break;
            Thread t = new Thread(new Runnable() {
                public void run() {
                    String brand = probeBrand(h);
                    if (brand != null) {
                        Device d = new Device();
                        d.host = h;
                        d.brand = brand;
                        out.add(d);
                    }
                }
            }, "probe-" + h);
            t.setDaemon(true);
            t.start();
            threads.add(t);
        }
        long until = System.currentTimeMillis() + 4000;
        for (Thread t : threads) {
            long left = until - System.currentTimeMillis();
            if (left <= 0) break;
            try { t.join(left); } catch (InterruptedException ignored) { }
        }
        return new ArrayList<Device>(out);
    }

    private static String mSearch(String st) {
        return "M-SEARCH * HTTP/1.1\r\n"
                + "HOST: 239.255.255.250:1900\r\n"
                + "MAN: \"ssdp:discover\"\r\n"
                + "MX: 2\r\n"
                + "ST: " + st + "\r\n"
                + "\r\n";
    }

    static String header(String resp, String name) {
        String[] lines = resp.split("\r\n");
        for (String line : lines) {
            int c = line.indexOf(':');
            if (c <= 0) continue;
            if (line.substring(0, c).trim().equalsIgnoreCase(name)) {
                return line.substring(c + 1).trim();
            }
        }
        return null;
    }

    static String hostOf(String url) {
        String u = url.trim();
        int schemeEnd = u.indexOf("://");
        if (schemeEnd > 0) u = u.substring(schemeEnd + 3);
        int slash = u.indexOf('/');
        if (slash > 0) u = u.substring(0, slash);
        int colon = u.indexOf(':');
        if (colon > 0) u = u.substring(0, colon);
        return u;
    }

    private static String fetch(String url, int timeoutMs) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(timeoutMs);
            c.setReadTimeout(timeoutMs);
            c.setRequestProperty("Connection", "close");
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            int total = 0;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
                total += n;
                if (total > 262144) break;
            }
            in.close();
            return new String(bos.toByteArray(), "UTF-8");
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static void classify(Device d, String xml) {
        if (xml == null) return;
        String lower = xml.toLowerCase(Locale.US);
        if (lower.contains("samsung")) {
            d.brand = BRAND_SAMSUNG;
        } else if (lower.contains("lg electronics") || lower.contains("webos")
                || lower.contains("lge") || lower.contains("<modelname>oled")
                || lower.contains("<modelname>lg")) {
            d.brand = BRAND_LG;
        }
        String friendly = between(xml, "<friendlyName>", "</friendlyName>");
        if (friendly != null) d.name = friendly.trim();
    }

    private static String between(String s, String a, String b) {
        int i = s.indexOf(a);
        if (i < 0) return null;
        int j = s.indexOf(b, i + a.length());
        if (j < 0) return null;
        return s.substring(i + a.length(), j);
    }

    private static boolean portOpen(String host, int port, int timeoutMs) {
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(host, port), timeoutMs);
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            try { s.close(); } catch (Exception ignored) { }
        }
    }

    public static String probeBrand(String host) {
        boolean lg = portOpen(host, 3000, 600);
        boolean ss = portOpen(host, 8001, 600);
        if (lg && !ss) return BRAND_LG;
        if (ss && !lg) return BRAND_SAMSUNG;
        if (lg) return BRAND_LG;
        return null;
    }

    /** Very small fallback: hosts seen in the ARP table, useful when multicast is blocked. */
    private static List<String> arpHosts() {
        List<String> hosts = new ArrayList<String>();
        try {
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.FileReader("/proc/net/arp"));
            String line;
            while ((line = r.readLine()) != null) {
                String[] parts = line.trim().split("\\s+");
                if (parts.length >= 4 && parts[0].matches("\\d+\\.\\d+\\.\\d+\\.\\d+")
                        && !"00:00:00:00:00:00".equals(parts[3])) {
                    hosts.add(parts[0]);
                }
            }
            r.close();
        } catch (Exception ignored) { }
        return hosts;
    }
}
