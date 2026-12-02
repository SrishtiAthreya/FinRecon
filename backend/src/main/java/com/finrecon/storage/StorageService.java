package com.finrecon.storage;

/** Raw uploaded files are kept immutable for audit and re-processing. */
public interface StorageService {

    /** Stores bytes and returns the key to read them back. Keys are content-addressed per organisation. */
    String put(Long orgId, String fileHash, String fileName, byte[] bytes);

    byte[] get(String key);
}
