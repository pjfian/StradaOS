package com.stradaos.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.GradientDrawable;
import android.media.browse.MediaBrowser;
import android.media.session.MediaController;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Explorar la biblioteca de la app de música elegida desde el inicio (Android 5+): descargas, listas, recientes…
 * Usa el mismo árbol que la app le da a Android Auto (MediaBrowserService), así que sirve con cualquier app de música
 * que funcione en Android Auto. Tocar una carpeta la abre; tocar una canción (o «Reproducir todo») la pone a sonar
 * sin salir del inicio. Solo se carga en Android 5+ (usa clases de la API 21).
 */
public class MusicBrowser {

    /** ¿La app tiene árbol para explorar? Devuelve su servicio, o null. */
    static ComponentName service(Context c, String pkg) {
        if (pkg == null) return null;
        try {
            Intent i = new Intent("android.media.browse.MediaBrowserService").setPackage(pkg);
            List<ResolveInfo> l = c.getPackageManager().queryIntentServices(i, PackageManager.GET_RESOLVED_FILTER);
            if (l == null || l.isEmpty()) return null;
            return new ComponentName(l.get(0).serviceInfo.packageName, l.get(0).serviceInfo.name);
        } catch (Throwable e) { return null; }
    }

    /** Un nivel del árbol: su id, su nombre y si se puede reproducir entero. */
    private static class Level {
        final String id; final CharSequence name; final boolean playable;
        Level(String id, CharSequence name, boolean playable) { this.id = id; this.name = name; this.playable = playable; }
    }

    private final Activity act;
    private final String appName;
    private final float S;
    private final List<Level> path = new ArrayList<Level>();
    private final List<MediaBrowser.MediaItem> items = new ArrayList<MediaBrowser.MediaItem>();
    private MediaBrowser browser;
    private MediaController controller;
    private String subscribed;
    private AlertDialog dialog;
    private TextView header, status;
    private ListView list;
    private Adapter adapter;

    private MusicBrowser(Activity a, String appName) {
        act = a;
        this.appName = appName;
        DisplayMetrics dm = a.getResources().getDisplayMetrics();
        float sw = dm.widthPixels, sh = dm.heightPixels;
        float k = sw >= sh ? Math.min(sw / 1024f, sh / 600f) : Math.min(sw / 600f, sh / 1024f);
        S = k > 0 ? k : 1f;
    }

    /**
     * Abre la ventana. openApp: botón «Abrir la app»; diag: botón «Diagnóstico» (lo que antes hacía el toque largo).
     * Devuelve false si la app no tiene árbol para explorar (quien llama decide qué hacer).
     */
    static boolean open(Activity a, String pkg, String appName, final Runnable openApp, final Runnable diag) {
        ComponentName cn = service(a, pkg);
        if (cn == null) return false;
        new MusicBrowser(a, appName != null ? appName : pkg).show(cn, openApp, diag);
        return true;
    }

    private int px(float v) { return Math.round(v * S); }

    private TextView text(CharSequence t, float sp, int color, boolean bold) {
        TextView tv = new TextView(act);
        tv.setText(t);
        tv.setTextColor(color);
        tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, sp * S);
        if (bold) tv.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        return tv;
    }

    private void show(ComponentName cn, final Runnable openApp, final Runnable diag) {
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        header = text(appName, 15, Main.MUTED, true);
        header.setPadding(px(4), 0, px(4), px(6));
        root.addView(header);
        status = text(I18n.t("Conectando…"), 16, Main.MUTED, false);
        status.setPadding(px(4), px(18), px(4), px(18));
        root.addView(status);
        list = new ListView(act);
        list.setDivider(null);
        list.setSelector(new GradientDrawable());
        adapter = new Adapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> p, View v, int pos, long id) { tap(pos); }
        });
        // alto fijo: la ventana no salta de tamaño al cambiar de carpeta
        root.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(330)));

        TB b = new TB(act, Main.dlg()).raw().wide();
        b.setTitle(I18n.t("Explorar música"));
        b.setView(root);
        b.setPositiveButton(I18n.t("Abrir la app"), new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int w) { if (openApp != null) openApp.run(); }
        });
        if (diag != null) b.setNeutralButton(I18n.t("Diagnóstico"), new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int w) { diag.run(); }
        });
        b.setNegativeButton(I18n.t("Cerrar"), null);
        dialog = b.create();
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            public void onDismiss(DialogInterface d) { close(); }
        });
        dialog.show();

        try {
            browser = new MediaBrowser(act, cn, new MediaBrowser.ConnectionCallback() {
                @Override public void onConnected() {
                    try { controller = new MediaController(act, browser.getSessionToken()); } catch (Throwable ignored) { }
                    path.clear();
                    path.add(new Level(browser.getRoot(), appName, false));
                    load();
                }
                @Override public void onConnectionFailed() { fail(I18n.t("La app no dejó explorar su música.")); }
                @Override public void onConnectionSuspended() { fail(I18n.t("Se perdió la conexión con la app.")); }
            }, null);
            browser.connect();
        } catch (Throwable e) {
            fail(I18n.t("La app no dejó explorar su música."));
        }
    }

    private void close() {
        try { if (browser != null && subscribed != null) browser.unsubscribe(subscribed); } catch (Throwable ignored) { }
        try { if (browser != null) browser.disconnect(); } catch (Throwable ignored) { }
        browser = null;
        controller = null;
    }

    private void fail(CharSequence why) {
        items.clear();
        adapter.notifyDataSetChanged();
        status.setText(why);
        status.setVisibility(View.VISIBLE);
    }

    /** Pide los hijos del nivel de arriba de la pila. */
    private void load() {
        if (browser == null || path.isEmpty()) return;
        final Level lv = path.get(path.size() - 1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < path.size(); i++) { if (i > 0) sb.append("  ›  "); sb.append(path.get(i).name); }
        header.setText(sb);
        items.clear();
        adapter.notifyDataSetChanged();
        status.setText(I18n.t("Cargando…"));
        status.setVisibility(View.VISIBLE);
        try {
            if (subscribed != null) browser.unsubscribe(subscribed);
            subscribed = lv.id;
            browser.subscribe(lv.id, new MediaBrowser.SubscriptionCallback() {
                @Override public void onChildrenLoaded(String parentId, List<MediaBrowser.MediaItem> children) {
                    if (!parentId.equals(subscribed)) return;
                    items.clear();
                    if (children != null) items.addAll(children);
                    adapter.notifyDataSetChanged();
                    list.setSelection(0);
                    if (items.isEmpty()) status.setText(I18n.t("No hay nada aquí."));
                    status.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
                }
                @Override public void onError(String parentId) {
                    if (parentId.equals(subscribed)) fail(I18n.t("No se pudo cargar esta lista."));
                }
            });
        } catch (Throwable e) {
            fail(I18n.t("No se pudo cargar esta lista."));
        }
    }

    /** Filas extra arriba de la lista: «‹ Atrás» fuera de la raíz y «▶ Reproducir todo» si el nivel se puede tocar entero. */
    private boolean hasBack() { return path.size() > 1; }
    private boolean hasPlayAll() { return !path.isEmpty() && path.get(path.size() - 1).playable; }
    private int extra() { return (hasBack() ? 1 : 0) + (hasPlayAll() ? 1 : 0); }

    private void tap(int pos) {
        if (hasBack() && pos == 0) { path.remove(path.size() - 1); load(); return; }
        if (hasPlayAll() && pos == (hasBack() ? 1 : 0)) { play(path.get(path.size() - 1).id); return; }
        int i = pos - extra();
        if (i < 0 || i >= items.size()) return;
        MediaBrowser.MediaItem it = items.get(i);
        if (it.isBrowsable()) {
            path.add(new Level(it.getMediaId(), title(it), it.isPlayable()));
            load();
        } else if (it.isPlayable()) {
            play(it.getMediaId());
        }
    }

    private void play(String mediaId) {
        try {
            controller.getTransportControls().playFromMediaId(mediaId, null);
            if (dialog != null) dialog.dismiss();
        } catch (Throwable e) {
            android.widget.Toast.makeText(act, I18n.t("No se pudo reproducir."), android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    private static CharSequence title(MediaBrowser.MediaItem it) {
        CharSequence t = it.getDescription().getTitle();
        return t != null ? t : it.getMediaId();
    }

    private class Adapter extends BaseAdapter {
        public int getCount() { return items.isEmpty() && extra() == 0 ? 0 : items.size() + extra(); }
        public Object getItem(int p) { return null; }
        public long getItemId(int p) { return p; }

        public View getView(int pos, View convert, ViewGroup parent) {
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(px(64));   // filas grandes: se tocan bien con el auto en marcha
            row.setPadding(px(10), px(6), px(10), px(6));
            String glyph; CharSequence main, sub = null; int color = Main.TEXT;
            if (hasBack() && pos == 0) { glyph = "‹"; main = I18n.t("Atrás"); color = Main.MUTED; }
            else if (hasPlayAll() && pos == (hasBack() ? 1 : 0)) { glyph = "▶"; main = I18n.t("Reproducir todo"); color = Main.RED; }
            else {
                MediaBrowser.MediaItem it = items.get(pos - extra());
                glyph = it.isBrowsable() ? "›" : "♪";
                main = title(it);
                sub = it.getDescription().getSubtitle();
            }
            TextView g = text(glyph, 24, color == Main.TEXT ? Main.MUTED : color, true);
            g.setGravity(Gravity.CENTER);
            row.addView(g, new LinearLayout.LayoutParams(px(40), ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout col = new LinearLayout(act);
            col.setOrientation(LinearLayout.VERTICAL);
            col.addView(text(main, 18, color, true));
            if (!TextUtils.isEmpty(sub)) col.addView(text(sub, 14, Main.MUTED, false));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            lp.leftMargin = px(8);
            row.addView(col, lp);
            return row;
        }
    }
}
