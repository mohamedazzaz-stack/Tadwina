package app.polya.notes;

import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Password-vault cryptography using only the platform providers.
 * File layout: [4-byte "TDVN"][1-byte version][16-byte salt][12-byte IV][ciphertext + 16-byte GCM tag].
 * The first 21 bytes are authenticated as additional data.
 */
final class VaultCrypto {
    static final byte[] MAGIC={'T','D','V','N'};
    static final int VERSION=1, SALT=16, IV=12, TAG_BITS=128, KEY_BITS=256, ITERATIONS=210_000;
    static final int PREFIX=MAGIC.length+1+SALT;
    static final int HEADER=PREFIX+IV;
    private static final SecureRandom RANDOM=new SecureRandom();

    private VaultCrypto() {}

    static byte[] randomBytes(int length) {
        byte[] data=new byte[length];
        RANDOM.nextBytes(data);
        return data;
    }

    static byte[] derive(char[] password,byte[] salt) throws GeneralSecurityException {
        PBEKeySpec spec=new PBEKeySpec(password,salt,ITERATIONS,KEY_BITS);
        try { return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(); }
        finally { spec.clearPassword(); }
    }

    static boolean valid(byte[] file) {
        if (file==null || file.length<HEADER+16) return false;
        for (int i=0;i<MAGIC.length;i++) if (file[i]!=MAGIC[i]) return false;
        return file[MAGIC.length]==VERSION;
    }

    static byte[] saltOf(byte[] file) {
        return Arrays.copyOfRange(file,MAGIC.length+1,PREFIX);
    }

    static byte[] seal(byte[] key,byte[] salt,byte[] plain) throws GeneralSecurityException {
        byte[] iv=randomBytes(IV);
        byte[] prefix=new byte[PREFIX];
        System.arraycopy(MAGIC,0,prefix,0,MAGIC.length);
        prefix[MAGIC.length]=VERSION;
        System.arraycopy(salt,0,prefix,MAGIC.length+1,SALT);
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,new SecretKeySpec(key,"AES"),new GCMParameterSpec(TAG_BITS,iv));
        cipher.updateAAD(prefix);
        byte[] encrypted=cipher.doFinal(plain);
        byte[] file=new byte[HEADER+encrypted.length];
        System.arraycopy(prefix,0,file,0,PREFIX);
        System.arraycopy(iv,0,file,PREFIX,IV);
        System.arraycopy(encrypted,0,file,HEADER,encrypted.length);
        return file;
    }

    /** Throws AEADBadTagException when the key is wrong or the file was modified. */
    static byte[] open(byte[] key,byte[] file) throws GeneralSecurityException {
        if (!valid(file)) throw new GeneralSecurityException("Invalid vault file");
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,new SecretKeySpec(key,"AES"),new GCMParameterSpec(TAG_BITS,file,PREFIX,IV));
        cipher.updateAAD(file,0,PREFIX);
        return cipher.doFinal(file,HEADER,file.length-HEADER);
    }

    static void wipe(byte[] data) { if (data!=null) Arrays.fill(data,(byte)0); }
    static void wipe(char[] data) { if (data!=null) Arrays.fill(data,'\0'); }

    // ---- Password generator ----
    static final String UPPER="ABCDEFGHIJKLMNOPQRSTUVWXYZ", LOWER="abcdefghijklmnopqrstuvwxyz",
        DIGITS="0123456789", SYMBOLS="!@#$%^&*_-+=?", AMBIGUOUS="0Ol1I";

    private static String filtered(String pool,boolean avoidAmbiguous) {
        if (!avoidAmbiguous) return pool;
        StringBuilder out=new StringBuilder();
        for (int i=0;i<pool.length();i++) if (AMBIGUOUS.indexOf(pool.charAt(i))<0) out.append(pool.charAt(i));
        return out.toString();
    }

    static String generate(int length,boolean upper,boolean lower,boolean digits,boolean symbols,boolean avoidAmbiguous) {
        length=Math.max(8,Math.min(32,length));
        java.util.ArrayList<String> pools=new java.util.ArrayList<>();
        if (upper) pools.add(filtered(UPPER,avoidAmbiguous));
        if (lower) pools.add(filtered(LOWER,avoidAmbiguous));
        if (digits) pools.add(filtered(DIGITS,avoidAmbiguous));
        if (symbols) pools.add(filtered(SYMBOLS,avoidAmbiguous));
        if (pools.isEmpty()) pools.add(filtered(LOWER,avoidAmbiguous));
        StringBuilder all=new StringBuilder();
        for (String pool:pools) all.append(pool);
        char[] result=new char[length];
        int index=0;
        // Guarantee at least one character from every selected group.
        for (String pool:pools) if (index<length) result[index++]=pool.charAt(RANDOM.nextInt(pool.length()));
        while (index<length) result[index++]=all.charAt(RANDOM.nextInt(all.length()));
        for (int i=length-1;i>0;i--) {
            int j=RANDOM.nextInt(i+1);
            char swap=result[i]; result[i]=result[j]; result[j]=swap;
        }
        String password=new String(result);
        wipe(result);
        return password;
    }

    /** 0 = empty, 1 = weak, 2 = fair, 3 = good, 4 = strong (rough entropy estimate). */
    static int strength(String password) {
        if (password==null || password.isEmpty()) return 0;
        boolean lower=false, upper=false, digit=false, symbol=false;
        for (int i=0;i<password.length();i++) {
            char c=password.charAt(i);
            if (c>='a' && c<='z') lower=true;
            else if (c>='A' && c<='Z') upper=true;
            else if (c>='0' && c<='9') digit=true;
            else symbol=true;
        }
        int pool=(lower ? 26 : 0)+(upper ? 26 : 0)+(digit ? 10 : 0)+(symbol ? 33 : 0);
        double bits=password.length()*(Math.log(Math.max(pool,2))/Math.log(2));
        if (bits<36) return 1;
        if (bits<60) return 2;
        if (bits<84) return 3;
        return 4;
    }
}
