package com.stradaos.launcher;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;

/**
 * «Encender el Wi-Fi al arrancar»: muchas pantallas apagan el Wi-Fi cada vez que se apaga el carro. Al encender
 * (arranque, o pantalla que vuelve después de un rato apagada) StradaOS lo enciende de nuevo, y lo intenta otra vez a
 * los pocos segundos porque algunas lo vuelven a apagar justo después de despertar. Si el usuario lo apaga a mano,
 * no se insiste hasta el próximo arranque.
 */
public class WifiOn {
    static final String PREF = "wifi_boot";
    private static boolean userOff;
    private static final Handler h = new Handler(Looper.getMainLooper());

    static boolean enabled(Context c) { return c.getSharedPreferences("launcher", 0).getBoolean(PREF, false); }

    /** El usuario apagó el Wi-Fi desde StradaOS: respetarlo hasta el próximo arranque. */
    static void userTurnedOff() { userOff = true; }

    /** Arranque o despertar: encender ahora y volver a mirar a los 5 y 20 s. */
    static void onWake(Context c) {
        if (!enabled(c)) return;
        userOff = false;
        final Context app = c.getApplicationContext();
        turnOn(app);
        for (long d : new long[]{5000, 20000}) h.postDelayed(new Runnable() { public void run() { if (!userOff) turnOn(app); } }, d);
    }

    private static void turnOn(Context c) {
        try {
            WifiManager wm = (WifiManager) c.getSystemService(Context.WIFI_SERVICE);
            if (wm != null && !wm.isWifiEnabled()) wm.setWifiEnabled(true);
        } catch (Throwable ignored) { }
    }
}
