package com.emvenhance.core.emv;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class Field55 {

    public interface TagReader {
        @Nullable
        byte[] read(int tag);
    }

    private static final class Tag {
        final int tag;
        final String name;

        Tag(int tag, String name) {
            this.tag = tag;
            this.name = name;
        }
    }

    private static final Tag[] TAGS = {
            new Tag(0x5F2A, "Transaction Currency Code"),
            new Tag(0x5F34, "PAN Sequence Number"),
            new Tag(0x82, "Application Interchange Profile"),
            new Tag(0x84, "Dedicated File Name (AID)"),
            new Tag(0x95, "Terminal Verification Results"),
            new Tag(0x9A, "Transaction Date"),
            new Tag(0x9C, "Transaction Type"),
            new Tag(0x9F02, "Amount, Authorized"),
            new Tag(0x9F03, "Amount, Other"),
            new Tag(0x9F09, "Application Version Number"),
            new Tag(0x9F10, "Issuer Application Data"),
            new Tag(0x9F21, "Transaction Time"),
            new Tag(0x9F1A, "Terminal Country Code"),
            new Tag(0x9F26, "Application Cryptogram"),
            new Tag(0x9F27, "Cryptogram Information Data"),
            new Tag(0x9F33, "Terminal Capabilities"),
            new Tag(0x9F34, "CVM Results"),
            new Tag(0x9F35, "Terminal Type"),
            new Tag(0x9F36, "Application Transaction Counter"),
            new Tag(0x9F37, "Unpredictable Number"),
            new Tag(0x9F41, "Transaction Sequence Counter"),
            new Tag(0x9F42, "Application Currency Code"),
            new Tag(0x9F53, "Transaction Category Code"),
            new Tag(0x9F1E, "Interface Device Serial Number"),
            new Tag(0x9F63, "Scheme-proprietary 9F63"),
            new Tag(0x9F66, "Terminal Transaction Qualifiers"),
    };

    private final String hex;
    private final int length;
    private final String present;
    private final String missing;
    private final Map<byte[], byte[]> tagValues;

    private Field55(String hex, int length, String present, String missing,
            Map<byte[], byte[]> tagValues) {
        this.hex = hex;
        this.length = length;
        this.present = present;
        this.missing = missing;
        this.tagValues = Collections.unmodifiableMap(tagValues);
    }

    public static Field55 read(TagReader reader) {
        return read(reader, null);
    }

    /**
     * Reads Field 55 TLV data using either {@code customTags} (deduplicated, preserving order) or
     * the default {@link #TAGS} set when {@code customTags} is {@code null} or empty.
     */
    public static Field55 read(TagReader reader, @Nullable int[] customTags) {
        ByteArrayOutputStream tlv = new ByteArrayOutputStream();
        StringBuilder present = new StringBuilder();
        StringBuilder missing = new StringBuilder();
        Map<byte[], byte[]> values = new LinkedHashMap<>();

        if (customTags != null && customTags.length > 0) {
            Set<Integer> seen = new LinkedHashSet<>();
            for (int rawTag : customTags) {
                if (!seen.add(rawTag)) {
                    continue;
                }
                readSingleTag(reader, rawTag, tagNameOf(rawTag), tlv, present, missing, values);
            }
        } else {
            for (Tag t : TAGS) {
                readSingleTag(reader, t.tag, t.name, tlv, present, missing, values);
            }
        }

        byte[] bytes = tlv.toByteArray();
        String missingTags = missing.length() == 0 ? "none" : missing.substring(1);
        return new Field55(toHex(bytes), bytes.length, present.toString(), missingTags, values);
    }

    private static void readSingleTag(TagReader reader, int tag, String name,
            ByteArrayOutputStream tlv, StringBuilder present, StringBuilder missing,
            Map<byte[], byte[]> values) {
        byte[] value = reader.read(tag);
        if (value == null || value.length == 0) {
            missing.append(' ').append(tagHex(tag));
        } else {
            byte[] tagBytes = tagToBytes(tag);
            writeTlv(tlv, tagBytes, value);
            values.put(tagBytes, Arrays.copyOf(value, value.length));
            present.append('\n').append(tagHex(tag)).append(' ').append(name)
                    .append(" = ").append(toHex(value));
        }
    }

    private static String tagNameOf(int tag) {
        for (Tag known : TAGS) {
            if (known.tag == tag) {
                return known.name;
            }
        }
        return "Tag " + tagHex(tag);
    }

    public String hex() {
        return hex;
    }

    public boolean isEmpty() {
        return length == 0;
    }

    @NonNull
    public Map<byte[], byte[]> tagValues() {
        return tagValues;
    }

    /** For the always-on log: sizes and tag numbers only, no values. */
    public String describeForLog() {
        return length + " bytes, " + tagValues.size() + " tags, missing: " + missing;
    }

    public String describe(@Nullable String source) {
        return "FIELD 55 (" + (source != null ? source + ", " : "") + length + " bytes)" + present
                + "\nmissing: " + missing
                + "\nhex: " + hex;
    }

    private static void writeTlv(ByteArrayOutputStream out, byte[] tagBytes, byte[] value) {
        out.write(tagBytes, 0, tagBytes.length);
        writeBerLength(out, value.length);
        out.write(value, 0, value.length);
    }

    private static byte[] tagToBytes(int tag) {
        if (tag <= 0xFF) {
            return new byte[]{(byte) tag};
        }
        if (tag <= 0xFFFF) {
            return new byte[]{(byte) (tag >> 8), (byte) tag};
        }
        return new byte[]{(byte) (tag >> 16), (byte) (tag >> 8), (byte) tag};
    }

    private static void writeBerLength(ByteArrayOutputStream out, int length) {
        if (length < 0x80) {
            out.write(length);
        } else if (length <= 0xFF) {
            out.write(0x81);
            out.write(length);
        } else {
            out.write(0x82);
            out.write((length >> 8) & 0xFF);
            out.write(length & 0xFF);
        }
    }

    private static String tagHex(int tag) {
        return Integer.toHexString(tag).toUpperCase(Locale.US);
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format(Locale.US, "%02X", b & 0xFF));
        }
        return sb.toString();
    }
}
