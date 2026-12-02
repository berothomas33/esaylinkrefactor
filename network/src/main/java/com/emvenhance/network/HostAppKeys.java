package com.emvenhance.network;

import com.emvenhance.network.crypto.Hex;

public final class HostAppKeys {

    public static final String AGGREGATOR_APP_KEY = "LKlEN/bz2UBkdefn3fGczJwyH3/69lS8";
    public static final String SYSTEM_APP_KEY = "EsrflzqTWI4/QhENXPCoSx0HJ/hTTGsZ";
    public static final String ACCOUNT_ID = "123009";
    public static final String DEFAULT_LANG = "en";

    public static final String MTOKEN = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJ1bmlxdWVfbmFtZSI6IjExMXwxMjMwMDl8MzUyMDE5MzMwNTUwMDQxfDEyNjUyOCIsIm5iZiI6MTc5MTc5MzkxMiwiZXhwIjoxNzkyMDUzMTEyLCJpYXQiOjE3OTE3OTM5MTJ9.iYeQYXxDHXP5F9GRWiQBn5Ta-yisIMOqwX-iTmQlM8Q";
    /**
     * The old app's {@code apiKey1 XOR apiKey2}, the base of every terminal's apiKey. Derived from
     * a known terminal's apiKey and its serial (apiKey XOR padSerialNumber(serial)), not copied
     * from the old app's encrypted literals.
     */
    private static final String API_KEY_BASE = "6889451DB8491058B92C1B94FDFD7F32";
    private static final int API_KEY_HEX = 32;

    private HostAppKeys() {
    }

    /**
     * The terminal's apiKey header, as the old app's {@code EncryptorHelper.getApiKey(serial)} =
     * {@code Encryptor.shuffleApiKey(apiKey1, apiKey2, serial)}: apiKey1 XOR apiKey2 XOR the
     * serial padded with 'f' to 32 hex. Every terminal has its own; the host answers 401 to
     * another terminal's.
     */
    public static String apiKey(String serialNumber) {
        byte[] key = Hex.decode(API_KEY_BASE);
        byte[] serial = Hex.decode(padSerialNumber(serialNumber));
        for (int i = 0; i < key.length; i++) {
            key[i] ^= serial[i];
        }
        return Hex.encode(key);
    }

    /**
     * The old app's {@code Encryptor.padSerialNumber}: the serial, then 'f' up to 32 hex. A serial
     * that is not hex or is longer than 32 fails here (the old app returned a null apiKey).
     */
    static String padSerialNumber(String serialNumber) {
        if (serialNumber == null || serialNumber.length() > API_KEY_HEX
                || !serialNumber.matches("[0-9A-Fa-f]*")) {
            throw new IllegalArgumentException("Serial number is not up to " + API_KEY_HEX
                    + " hex digits: " + (serialNumber == null ? "null" : serialNumber.length() + " chars"));
        }
        StringBuilder padded = new StringBuilder(serialNumber);
        while (padded.length() < API_KEY_HEX) {
            padded.append('f');
        }
        return padded.toString();
    }
}
