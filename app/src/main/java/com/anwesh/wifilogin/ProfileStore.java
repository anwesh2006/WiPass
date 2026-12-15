package com.anwesh.wifilogin;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class ProfileStore {
    private static final String KEY = "captive_portal_profiles_v1";
    private final AtomicFile file;

    ProfileStore(Context context) {
        file = new AtomicFile(new File(context.getNoBackupFilesDir(), "profiles.enc"));
    }

    List<Profile> load() throws Exception {
        byte[] stored;
        try {
            stored = file.readFully();
        } catch (FileNotFoundException missing) {
            return new ArrayList<>();
        }

        ByteBuffer data = ByteBuffer.wrap(stored);
        byte[] iv = new byte[12];
        data.get(iv);
        byte[] ciphertext = new byte[data.remaining()];
        data.get(ciphertext);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, iv));
        JSONArray rows = new JSONArray(new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8));
        List<Profile> profiles = new ArrayList<>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            profiles.add(new Profile(Profile.Match.valueOf(row.getString("match")),
                    row.getString("pattern"), URI.create(row.getString("portal")),
                    row.getString("username"), row.getString("password")));
        }
        return profiles;
    }

    void save(List<Profile> profiles) throws Exception {
        JSONArray rows = new JSONArray();
        for (Profile profile : profiles) {
            rows.put(new JSONObject().put("match", profile.match().name())
                    .put("pattern", profile.pattern()).put("portal", profile.portal().toString())
                    .put("username", profile.username()).put("password", profile.password()));
        }
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key());
        byte[] encrypted = cipher.doFinal(rows.toString().getBytes(StandardCharsets.UTF_8));

        FileOutputStream output = file.startWrite();
        try {
            output.write(cipher.getIV());
            output.write(encrypted);
            file.finishWrite(output);
        } catch (Exception failure) {
            file.failWrite(output);
            throw failure;
        }
    }

    private SecretKey key() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        SecretKey saved = (SecretKey) store.getKey(KEY, null);
        if (saved != null) return saved;
        KeyGenerator generator = KeyGenerator.getInstance("AES", "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(KEY,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
        return generator.generateKey();
    }
}
