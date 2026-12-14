package id.teldrive.portable;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.SecureRandom;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Penyimpanan konfigurasi. Secret (db url VPS, signing-key, data-key)
 * dienkripsi AES-GCM dengan kunci Android Keystore (tidak pernah plaintext di
 * SharedPreferences). Catatan: saat Teldrive berjalan, config.toml tetap harus
 * ditulis ke direktori privat aplikasi (lihat TeldriveManager).
 */
final class ConfigStore {
    private static final String KEYSTORE = "AndroidKeyStore";
    private static final String ALIAS = "teldrive_portable_cfg_v1";
    static final String DEFAULT_LISTEN = "127.0.0.1:8080";
    static final String DEFAULT_TD_ARGS = "serve --config {CONFIG} --http-address {LISTEN}";

    private final SharedPreferences sp;

    ConfigStore(Context c) {
        sp = c.getSharedPreferences("teldrive_cfg", Context.MODE_PRIVATE);
    }

    // ---- nilai biasa ----
    String getListen() {
        return sp.getString("listen", DEFAULT_LISTEN);
    }

    void setListen(String v) {
        sp.edit().putString("listen", v).apply();
    }

    int getPort() {
        String l = getListen();
        try {
            return Integer.parseInt(l.substring(l.lastIndexOf(':') + 1).trim());
        } catch (RuntimeException e) {
            return 8080;
        }
    }

    /** Mode read-only (default AKTIF): proxy hanya meneruskan GET/HEAD, job latar Teldrive dimatikan. */
    boolean isReadOnly() {
        return sp.getBoolean("read_only", true);
    }

    void setReadOnly(boolean v) {
        sp.edit().putBoolean("read_only", v).apply();
    }

    /** URL untuk WebView/probe: selalu lewat loopback. */
    String baseUrl() {
        return "http://127.0.0.1:" + getPort();
    }

    /** Argumen CLI Teldrive. Placeholder: {CONFIG}, {LISTEN}. BELUM diverifikasi di perangkat. */
    String getTdArgs() {
        return sp.getString("td_args", DEFAULT_TD_ARGS);
    }

    void setTdArgs(String v) {
        sp.edit().putString("td_args", v).apply();
    }

    // ---- secret ----
    String getDbUrl() {
        return nz(getSecret("db_url"));
    }

    void setDbUrl(String v) {
        putSecret("db_url", v);
    }

    String getSigningKey() {
        return nz(getSecret("signing_key"));
    }

    void setSigningKey(String v) {
        putSecret("signing_key", v);
    }

    String getDataKey() {
        return nz(getSecret("data_key"));
    }

    void setDataKey(String v) {
        putSecret("data_key", v);
    }

    static String randomHex(int bytes) {
        byte[] b = new byte[bytes];
        new SecureRandom().nextBytes(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    // ---- enkripsi ----
    private SecretKey key() throws GeneralSecurityException, java.io.IOException {
        KeyStore ks = KeyStore.getInstance(KEYSTORE);
        ks.load(null);
        if (!ks.containsAlias(ALIAS)) {
            KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
            kg.init(new KeyGenParameterSpec.Builder(ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build());
            return kg.generateKey();
        }
        return (SecretKey) ks.getKey(ALIAS, null);
    }

    private void putSecret(String name, String plain) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key());
            byte[] iv = c.getIV();
            byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            String packed = Base64.encodeToString(iv, Base64.NO_WRAP) + ":"
                    + Base64.encodeToString(ct, Base64.NO_WRAP);
            sp.edit().putString("s_" + name, packed).apply();
        } catch (GeneralSecurityException | java.io.IOException e) {
            throw new IllegalStateException("Gagal menyimpan secret '" + name + "': " + e.getMessage(), e);
        }
    }

    private String getSecret(String name) {
        String packed = sp.getString("s_" + name, null);
        if (packed == null) return null;
        try {
            int i = packed.indexOf(':');
            byte[] iv = Base64.decode(packed.substring(0, i), Base64.NO_WRAP);
            byte[] ct = Base64.decode(packed.substring(i + 1), Base64.NO_WRAP);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, iv));
            return new String(c.doFinal(ct), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | java.io.IOException | RuntimeException e) {
            LogBuffer.log("config", "Gagal membaca secret '" + name + "': " + e.getClass().getSimpleName());
            return null;
        }
    }
}
