package com.kiosq.security.crypto;

/** Thrown when an encrypted delivery PIN fails authentication or cannot be decrypted. Carries no crypto detail. */
public class PinDecryptionException extends Exception {

    public PinDecryptionException() {
        super("PIN decryption failed");
    }
}
