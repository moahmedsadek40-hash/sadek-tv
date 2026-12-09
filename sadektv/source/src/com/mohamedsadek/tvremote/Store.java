package com.mohamedsadek.tvremote;

/** Where a paired TV credential is remembered between runs. */
public interface Store {
    String get(String key);
    void put(String key, String value);
}
