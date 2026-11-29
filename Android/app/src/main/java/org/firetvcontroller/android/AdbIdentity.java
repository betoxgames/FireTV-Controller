package org.firetvcontroller.android;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;

final class AdbIdentity implements AdbConnection.Identity {
    private static final String ALIAS = "local-adb";
    private static final byte[] SHA1_DIGEST_INFO = {
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14
    };
    private final KeyPair keys;

    AdbIdentity() throws IOException, GeneralSecurityException {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(ALIAS)) {
            keys = new KeyPair(store.getCertificate(ALIAS).getPublicKey(),
                    (java.security.PrivateKey) store.getKey(ALIAS, null));
        } else {
            KeyPairGenerator generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore");
            generator.initialize(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                    .setKeySize(2048)
                    .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256)
                    .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                    .build());
            keys = generator.generateKeyPair();
        }
    }

    @Override public byte[] sign(byte[] token) throws GeneralSecurityException {
        Signature signature = Signature.getInstance("NONEwithRSA");
        signature.initSign(keys.getPrivate());
        // adbd gives us the SHA-1 digest. Apply PKCS#1 padding to its DigestInfo once.
        signature.update(SHA1_DIGEST_INFO);
        signature.update(token);
        return signature.sign();
    }

    @Override public byte[] publicKey() {
        RSAPublicKey key = (RSAPublicKey) keys.getPublic();
        BigInteger modulus = key.getModulus();
        BigInteger radix = BigInteger.ONE.shiftLeft(32);
        int n0inv = modulus.mod(radix).modInverse(radix).negate().intValue();
        BigInteger rr = BigInteger.ONE.shiftLeft(4096).mod(modulus);
        ByteBuffer wire = AdbConnection.little(524).putInt(64).putInt(n0inv);
        putWords(wire, modulus);
        putWords(wire, rr);
        wire.putInt(key.getPublicExponent().intValue());
        String encoded = Base64.encodeToString(wire.array(), Base64.NO_WRAP);
        return (encoded + " Control-remoto\0").getBytes(StandardCharsets.US_ASCII);
    }

    private static void putWords(ByteBuffer buffer, BigInteger value) {
        for (int i = 0; i < 64; i++) buffer.putInt(value.shiftRight(i * 32).intValue());
    }
}
