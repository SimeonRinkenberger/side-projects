package com.simeon.home;

import android.content.Context;
import android.util.Base64;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;

/**
 * Just enough of the adb wire protocol to run one shell command through the TV's own network adb (127.0.0.1:5555).
 *
 * The phone remote uses it to start {@link Injector} as the shell user, which may press keys in any app.
 * The first time, the TV asks "Allow USB debugging?" for this app's key; with "Always allow" ticked, later starts are silent.
 */
final class Adb {
    static final int PORT = 5555;
    private static final int CNXN = 0x4e584e43, AUTH = 0x48545541, OPEN = 0x4e45504f, OKAY = 0x59414b4f, CLSE = 0x45534c43, WRTE = 0x45545257;
    private static final int VERSION = 0x01000001, MAX_DATA = 4096;
    private static final int AUTH_TOKEN = 1, AUTH_SIGNATURE = 2, AUTH_RSAPUBLICKEY = 3;
    // PKCS#1 v1.5 padding plus the SHA-1 DigestInfo header: adbd's token stands in for the hash.
    private static final byte[] SHA1_PREFIX = {0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14};

    /** Thrown when adbd doesn't know this app's key and nobody accepted the prompt on the TV in time. */
    static class NotAllowed extends IOException {
        NotAllowed() { super("Not allowed on the TV yet"); }
    }

    /**
     * Runs {@code cmd} and returns its output. If the TV has to ask first, {@code onPrompt} runs and this waits
     * up to {@code allowWaitMs} for someone to accept.
     */
    static String shell(Context c, String cmd, int allowWaitMs, Runnable onPrompt) throws IOException {
        KeyPair key;
        try { key = key(c); } catch (GeneralSecurityException e) { throw new IOException(e); }
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", PORT), 3000);
            s.setSoTimeout(5000);
            DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
            OutputStream out = s.getOutputStream();
            send(out, CNXN, VERSION, MAX_DATA, "host::\0".getBytes("UTF-8"));

            boolean signed = false;
            while (true) {
                Msg m;
                try { m = read(in); } catch (SocketTimeoutException e) { throw signed ? new NotAllowed() : e; }
                if (m.cmd == CNXN) break;
                if (m.cmd != AUTH || m.arg0 != AUTH_TOKEN) throw new IOException("adb: unexpected reply");
                if (!signed) {
                    send(out, AUTH, AUTH_SIGNATURE, 0, sign((RSAPrivateKey) key.getPrivate(), m.data));
                    signed = true;
                } else {
                    // Unknown key: offer it, which puts the "Allow USB debugging?" box up on the TV.
                    send(out, AUTH, AUTH_RSAPUBLICKEY, 0, publicKey((RSAPublicKey) key.getPublic()));
                    s.setSoTimeout(allowWaitMs);
                    if (onPrompt != null) onPrompt.run();
                }
            }
            s.setSoTimeout(15000);

            send(out, OPEN, 1, 0, ("shell:" + cmd + "\0").getBytes("UTF-8"));
            ByteArrayOutputStream result = new ByteArrayOutputStream();
            while (true) {
                Msg m = read(in);
                if (m.cmd == WRTE) {
                    result.write(m.data);
                    send(out, OKAY, 1, m.arg0, new byte[0]);
                } else if (m.cmd == CLSE) {
                    break;
                }
            }
            return result.toString("UTF-8");
        }
    }

    private static class Msg {
        int cmd, arg0, arg1;
        byte[] data;
    }

    private static void send(OutputStream out, int cmd, int arg0, int arg1, byte[] data) throws IOException {
        int sum = 0;
        for (byte b : data) sum += b & 0xff;
        ByteBuffer h = ByteBuffer.allocate(24 + data.length).order(ByteOrder.LITTLE_ENDIAN);
        h.putInt(cmd).putInt(arg0).putInt(arg1).putInt(data.length).putInt(sum).putInt(~cmd).put(data);
        out.write(h.array());
        out.flush();
    }

    private static Msg read(DataInputStream in) throws IOException {
        byte[] head = new byte[24];
        in.readFully(head);
        ByteBuffer h = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN);
        Msg m = new Msg();
        m.cmd = h.getInt();
        m.arg0 = h.getInt();
        m.arg1 = h.getInt();
        int len = h.getInt();
        if (len < 0 || len > 1 << 20) throw new IOException("adb: bad length");
        m.data = new byte[len];
        in.readFully(m.data);
        return m;
    }

    private static byte[] sign(RSAPrivateKey k, byte[] token) {
        int size = (k.getModulus().bitLength() + 7) / 8;
        byte[] block = new byte[size];
        int pad = size - SHA1_PREFIX.length - token.length;
        block[1] = 0x01;
        for (int i = 2; i < pad - 1; i++) block[i] = (byte) 0xff;
        System.arraycopy(SHA1_PREFIX, 0, block, pad, SHA1_PREFIX.length);
        System.arraycopy(token, 0, block, pad + SHA1_PREFIX.length, token.length);
        byte[] sig = new BigInteger(1, block).modPow(k.getPrivateExponent(), k.getModulus()).toByteArray();
        byte[] fixed = new byte[size];
        int n = Math.min(sig.length, size);
        System.arraycopy(sig, sig.length - n, fixed, size - n, n);
        return fixed;
    }

    /** The key in adb's own format: base64 of {words, n0inv, n[], rr[], e} as little-endian 32-bit words, then a name. */
    private static byte[] publicKey(RSAPublicKey k) throws IOException {
        BigInteger n = k.getModulus();
        int words = n.bitLength() / 32;
        BigInteger r32 = BigInteger.ONE.shiftLeft(32);
        BigInteger rr = BigInteger.ONE.shiftLeft(words * 32 * 2).mod(n);
        ByteBuffer b = ByteBuffer.allocate(4 * (3 + 2 * words)).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(words);
        b.putInt(r32.subtract(n.mod(r32).modInverse(r32)).intValue());
        for (int i = 0; i < words; i++) b.putInt(n.shiftRight(32 * i).intValue());
        for (int i = 0; i < words; i++) b.putInt(rr.shiftRight(32 * i).intValue());
        b.putInt(k.getPublicExponent().intValue());
        return (Base64.encodeToString(b.array(), Base64.NO_WRAP) + " Home phone remote@tv\0").getBytes("UTF-8");
    }

    private static KeyPair key(Context c) throws GeneralSecurityException, IOException {
        File priv = new File(c.getFilesDir(), "adbkey"), pub = new File(c.getFilesDir(), "adbkey.pub");
        KeyFactory f = KeyFactory.getInstance("RSA");
        if (priv.exists() && pub.exists()) {
            return new KeyPair(f.generatePublic(new X509EncodedKeySpec(readAll(pub))), f.generatePrivate(new PKCS8EncodedKeySpec(readAll(priv))));
        }
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        KeyPair kp = g.generateKeyPair();
        try (FileOutputStream o = new FileOutputStream(pub)) { o.write(kp.getPublic().getEncoded()); }
        try (FileOutputStream o = new FileOutputStream(priv)) { o.write(kp.getPrivate().getEncoded()); }
        return kp;
    }

    private static byte[] readAll(File f) throws IOException {
        byte[] b = new byte[(int) f.length()];
        try (DataInputStream in = new DataInputStream(new FileInputStream(f))) { in.readFully(b); }
        return b;
    }
}
