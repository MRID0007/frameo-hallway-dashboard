package com.example.hallwayframe;

import android.content.Context;
import android.util.Log;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.util.Collection;
import java.util.Enumeration;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;

/**
 * The way to the house. Home Assistant (its WebSocket and REST APIs, and the files it serves under /local) is
 * reached through its Cloudflare tunnel at https://ha.example.com, never by an address on the LAN.
 *
 * The frame runs Android 6, whose list of trusted certificate authorities stopped in 2016. It has none of the
 * roots Cloudflare's issuers use now (Google Trust Services, Let's Encrypt's ISRG, SSL.com); it accepts today's
 * certificate only by way of an old cross-signature that runs out in January 2028, and would refuse one from
 * Let's Encrypt outright. So the app carries those roots itself (assets/roots.pem, exported from a current
 * system root store) and trusts them alongside the system's own.
 */
final class Net {

    /** Home Assistant, as published through Cloudflare. */
    static final String HOME = Secrets.HA_HOST;          // secrets.properties
    static final String HOME_URL = "https://" + HOME;

    private static Context app;
    private static SSLSocketFactory factory;

    private Net() {}

    /** Call once at start. (The certificates themselves are read on first use, off the UI thread.) */
    static void init(Context c) { app = c.getApplicationContext(); }

    private static synchronized SSLSocketFactory factory() {
        if (factory == null) factory = build();
        return factory;
    }

    private static SSLSocketFactory build() {
        try {
            KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
            ks.load(null, null);
            int sys = 0, own = 0;
            try {                                                    // everything the system trusts (and the user has not switched off)
                KeyStore store = KeyStore.getInstance("AndroidCAStore");
                store.load(null, null);
                for (Enumeration<String> e = store.aliases(); e.hasMoreElements(); ) {
                    String alias = e.nextElement();
                    Certificate cert = store.getCertificate(alias);
                    if (cert != null) { ks.setCertificateEntry(alias, cert); sys++; }
                }
            } catch (Exception e) { Log.w("FRAME", "tls: the system's certificate list could not be read: " + e); }
            InputStream is = app.getAssets().open("roots.pem");
            Collection<? extends Certificate> mine = CertificateFactory.getInstance("X.509").generateCertificates(is);
            is.close();
            for (Certificate cert : mine) ks.setCertificateEntry("frame-root-" + (own++), cert);
            TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            tmf.init(ks);
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, tmf.getTrustManagers(), null);
            Log.i("FRAME", "tls: trusting " + sys + " system roots and " + own + " carried in the app");
            return ctx.getSocketFactory();
        } catch (Exception e) {
            Log.w("FRAME", "tls: the app's own roots could not be loaded (" + e + "); using the system's list alone");
            return (SSLSocketFactory) SSLSocketFactory.getDefault();
        }
    }

    /** Open an http(s) request; https ones trust the app's roots as well as the system's. */
    static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        if (c instanceof HttpsURLConnection) ((HttpsURLConnection) c).setSSLSocketFactory(factory());
        return c;
    }

    /** A plain TCP connection, trying each of the host's addresses in turn. */
    static Socket dial(String host, int port, int timeoutMs) throws IOException {
        IOException last = null;
        for (InetAddress a : InetAddress.getAllByName(host)) {
            Socket s = new Socket();
            try { s.connect(new InetSocketAddress(a, port), timeoutMs); return s; }
            catch (IOException e) { last = e; try { s.close(); } catch (Exception x) {} }
        }
        throw last != null ? last : new IOException("no address for " + host);
    }

    /**
     * A TLS connection to a host with its certificate checked for that name (for the WebSocket, which
     * HttpsURLConnection cannot carry). The caller sets its own read timeout afterwards.
     */
    static SSLSocket secure(String host, int port, int timeoutMs) throws IOException {
        Socket plain = dial(host, port, timeoutMs);
        try {
            plain.setSoTimeout(timeoutMs);                           // a handshake that stalls is given up on
            SSLSocket s = (SSLSocket) factory().createSocket(plain, host, port, true);       // (the name is sent, so Cloudflare knows which site)
            s.startHandshake();
            if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, s.getSession()))
                throw new IOException("the certificate presented is not for " + host);
            return s;
        } catch (IOException e) { try { plain.close(); } catch (Exception x) {} throw e; }
        catch (RuntimeException e) { try { plain.close(); } catch (Exception x) {} throw new IOException(String.valueOf(e)); }
    }
}
