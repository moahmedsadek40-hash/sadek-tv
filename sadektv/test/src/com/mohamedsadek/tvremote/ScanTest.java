package com.mohamedsadek.tvremote;

import java.util.List;

public class ScanTest {
    public static void main(String[] a) throws Exception {
        long t0 = System.currentTimeMillis();
        List<Discovery.Device> found = Discovery.scan(Integer.parseInt(a[0]));
        long dt = System.currentTimeMillis() - t0;
        System.out.println("scan took " + dt + " ms, devices=" + found.size());
        for (Discovery.Device d : found) System.out.println("  " + d.label());
        System.out.println("identify(127.0.0.1) -> " + Discovery.identify("127.0.0.1").brand);
        System.out.println("header parse: " + Discovery.header("HTTP/1.1 200 OK\r\nLOCATION: http://192.168.1.9:1234/x.xml\r\nST: y\r\n", "location"));
        System.out.println("hostOf: " + Discovery.hostOf("http://192.168.1.9:1234/x.xml"));
    }
}
