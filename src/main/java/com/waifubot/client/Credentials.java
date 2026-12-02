package com.waifubot.client;

import com.sun.jna.Native;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.WString;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.win32.StdCallLibrary;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;

public final class Credentials {
    static final int KEY_LIMIT = 1024;
    private static final int CRED_TYPE_GENERIC = 1;
    private static final int CRED_PERSIST_LOCAL_MACHINE = 2;
    private static final int ERROR_NOT_FOUND = 1168;
    private static final Map<URI, String> SESSION_KEYS = new HashMap<>();

    private Credentials() {}

    static boolean isPersistent() {
        return Platform.isWindows();
    }

    static String read(URI endpoint) {
        if (!isPersistent()) {
            return SESSION_KEYS.getOrDefault(endpoint, "");
        }
        return withWindows(vault -> {
            PointerByReference result = new PointerByReference();
            if (!vault.CredReadW(target(endpoint), CRED_TYPE_GENERIC, 0, result)) {
                if (Native.getLastError() == ERROR_NOT_FOUND) {
                    return "";
                }
                throw new BotException("settings.vault_error");
            }
            Pointer memory = result.getValue();
            try {
                Credential entry = new Credential(memory);
                if (entry.blobSize == 0) {
                    return "";
                }
                byte[] bytes = entry.blob.getByteArray(0, entry.blobSize);
                try {
                    return new String(bytes, StandardCharsets.UTF_8);
                } finally {
                    Arrays.fill(bytes, (byte) 0);
                }
            } finally {
                vault.CredFree(memory);
            }
        });
    }

    static void save(URI endpoint, String key) {
        if (!isPersistent()) {
            SESSION_KEYS.put(endpoint, key);
            return;
        }
        withWindows(vault -> {
            byte[] bytes = key.getBytes(StandardCharsets.UTF_8);
            long address = Native.malloc(bytes.length);
            if (address == 0) {
                Arrays.fill(bytes, (byte) 0);
                throw new BotException("settings.vault_error");
            }
            Pointer blob = new Pointer(address);
            try {
                blob.write(0, bytes, 0, bytes.length);
                Credential entry = new Credential();
                entry.type = CRED_TYPE_GENERIC;
                entry.targetName = target(endpoint);
                entry.blobSize = bytes.length;
                entry.blob = blob;
                entry.persist = CRED_PERSIST_LOCAL_MACHINE;
                entry.userName = new WString("WaifuBot");
                if (!vault.CredWriteW(entry, 0)) {
                    throw new BotException("settings.vault_error");
                }
            } finally {
                blob.clear(bytes.length);
                Native.free(address);
                Arrays.fill(bytes, (byte) 0);
            }
            return null;
        });
    }

    static void remove(URI endpoint) {
        if (!isPersistent()) {
            SESSION_KEYS.remove(endpoint);
            return;
        }
        withWindows(vault -> {
            if (!vault.CredDeleteW(target(endpoint), CRED_TYPE_GENERIC, 0)
                    && Native.getLastError() != ERROR_NOT_FOUND) {
                throw new BotException("settings.vault_error");
            }
            return null;
        });
    }

    static String validate(String key) {
        String clean = key.strip();
        if (clean.length() > KEY_LIMIT || clean.chars().anyMatch(c -> c < 33 || c > 126)) {
            throw new BotException("settings.bad_key");
        }
        return clean;
    }

    private static WString target(URI endpoint) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(endpoint.toASCIIString().getBytes(StandardCharsets.UTF_8));
            return new WString("WaifuBot/" + HexFormat.of().formatHex(hash));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static <T> T withWindows(java.util.function.Function<Vault, T> operation) {
        try {
            return operation.apply(Windows.INSTANCE);
        } catch (LinkageError e) {
            throw new BotException("settings.vault_error");
        }
    }

    private static final class Windows {
        private static final Vault INSTANCE = Native.load("Advapi32", Vault.class);
    }

    public interface Vault extends StdCallLibrary {
        boolean CredReadW(WString target, int type, int flags, PointerByReference result);
        boolean CredWriteW(Credential credential, int flags);
        boolean CredDeleteW(WString target, int type, int flags);
        void CredFree(Pointer buffer);
    }

    @Structure.FieldOrder({"flags", "type", "targetName", "comment", "lastWrittenLow", "lastWrittenHigh",
            "blobSize", "blob", "persist", "attributeCount", "attributes", "targetAlias", "userName"})
    public static class Credential extends Structure {
        public int flags;
        public int type;
        public WString targetName;
        public WString comment;
        public int lastWrittenLow;
        public int lastWrittenHigh;
        public int blobSize;
        public Pointer blob;
        public int persist;
        public int attributeCount;
        public Pointer attributes;
        public WString targetAlias;
        public WString userName;

        public Credential() {}

        public Credential(Pointer memory) {
            super(memory);
            read();
        }
    }
}
