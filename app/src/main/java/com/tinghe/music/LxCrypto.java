package com.tinghe.music;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Locale;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

final class LxCrypto {
    private LxCrypto() {}

    static String aes(String data, String mode, String key, String iv) throws GeneralSecurityException {
        String normalized = mode.toLowerCase(Locale.ROOT);
        String transformation;
        if (normalized.matches("aes-(128|192|256)-cbc") || normalized.equals("cbc")
                || normalized.equals("aes/cbc/pkcs5padding")) transformation = "AES/CBC/PKCS5Padding";
        else if (normalized.matches("aes-(128|192|256)-ecb") || normalized.equals("ecb")
                || normalized.equals("aes/ecb/pkcs5padding")) transformation = "AES/ECB/PKCS5Padding";
        else throw new GeneralSecurityException("Unsupported AES mode");

        Cipher cipher = Cipher.getInstance(transformation);
        SecretKeySpec secret = new SecretKeySpec(Base64.getDecoder().decode(key), "AES");
        if (transformation.contains("/CBC/")) {
            cipher.init(Cipher.ENCRYPT_MODE, secret, new IvParameterSpec(Base64.getDecoder().decode(iv)));
        } else cipher.init(Cipher.ENCRYPT_MODE, secret);
        return Base64.getEncoder().encodeToString(cipher.doFinal(Base64.getDecoder().decode(data)));
    }

    static String rsa(String data, String key, String padding) throws GeneralSecurityException {
        String transformation = switch (padding.toLowerCase(Locale.ROOT)) {
            case "3", "none", "rsa_no_padding", "rsa/ecb/nopadding" -> "RSA/ECB/NoPadding";
            case "4", "oaep", "rsa_pkcs1_oaep_padding" -> "RSA/ECB/OAEPWithSHA-1AndMGF1Padding";
            case "", "1", "pkcs1", "rsa_pkcs1_padding", "rsa/ecb/pkcs1padding" -> "RSA/ECB/PKCS1Padding";
            default -> throw new GeneralSecurityException("Unsupported RSA padding");
        };
        String publicKey = key.replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----", "").replaceAll("\\s+", "");
        X509EncodedKeySpec spec = new X509EncodedKeySpec(Base64.getDecoder().decode(publicKey));
        Cipher cipher = Cipher.getInstance(transformation);
        cipher.init(Cipher.ENCRYPT_MODE, KeyFactory.getInstance("RSA").generatePublic(spec));
        return Base64.getEncoder().encodeToString(cipher.doFinal(Base64.getDecoder().decode(data)));
    }
}
