package com.dyx.market.types.security;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
/** Ciphertext has no key material. The master key is supplied only by deployment configuration. */
public final class ResourceSecretCodec {
    private final byte[] key;
    public ResourceSecretCodec(String encoded){try{key=Base64.getDecoder().decode(encoded==null?"":encoded);if(key.length!=32)throw new IllegalArgumentException();}catch(RuntimeException e){throw new IllegalStateException("Resource master key must be 32 base64-encoded bytes");}}
    public String encrypt(String secret,String resource){try{
        byte[] nonce=new byte[12];new SecureRandom().nextBytes(nonce);Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,new SecretKeySpec(key,"AES"),new GCMParameterSpec(128,nonce));cipher.updateAAD(resource.getBytes(StandardCharsets.UTF_8));
        return "v1."+Base64.getEncoder().encodeToString(nonce)+"."+Base64.getEncoder().encodeToString(cipher.doFinal(secret.getBytes(StandardCharsets.UTF_8)));
    }catch(Exception e){throw new IllegalStateException("Resource encryption unavailable");}}
    public String decrypt(String encoded,String resource){try{
        String[] fields=encoded.split("\\.",-1);if(fields.length!=3||!"v1".equals(fields[0]))throw new IllegalArgumentException();byte[] nonce=Base64.getDecoder().decode(fields[1]);if(nonce.length!=12)throw new IllegalArgumentException();
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,new SecretKeySpec(key,"AES"),new GCMParameterSpec(128,nonce));cipher.updateAAD(resource.getBytes(StandardCharsets.UTF_8));return new String(cipher.doFinal(Base64.getDecoder().decode(fields[2])),StandardCharsets.UTF_8);
    }catch(Exception e){throw new IllegalStateException("Resource secret cannot be decoded");}}
}
