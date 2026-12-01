package com.a6kmods;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.FileInputStream;
import java.io.ByteArrayOutputStream;

/**
 * A6K Mods: installs, checks and removes the ILCE-6000 3.21 Mods menu (Look, PhotonBin 6MP,
 * PerfFix test row) without a computer.
 *
 * Runs the bundled installer through Sony IPC, using the same shell API as
 * OpenMemories-Tweak. No companion app or network service is required.
 *
 * Keys (scan codes as in a6k-gba): up/down move, shutter or AEL chooses, MENU quits. The centre
 * button is not used: on a camera it also reaches the camera's own UI.
 */
public class ModsActivity extends Activity {
    static { System.loadLibrary("a6kshell"); }
    private static native void nativeExec(String command) throws java.io.IOException;

    static final int SC_UP = 103, SC_DOWN = 108, SC_S2 = 518, SC_AEL = 532, SC_MENU = 514, SC_MENU2 = 229;
    static final String[] ITEMS = { "Install mods", "Status", "Remove mods", "About", "Quit" };
    static final String[] CMDS = { "install", "status", "revert", "about", null };

    static final String CREDITS =
        "A6K Mods credits\n\n"
      + "Sony shell API reference: OpenMemories-Tweak by ma1co (MIT, 2016)\n"
      + "  github.com/ma1co/OpenMemories-Tweak\n"
      + "  Standalone execution via OpenMemories-Platform Sony IPC shell API.\n\n"
      + "Camera native code: OpenMemories-Platform by ma1co (MIT)\n"
      + "  github.com/ma1co/OpenMemories-Platform\n\n"
      + "Mods: bionz-x-research by ivica00 (MIT)\n"
      + "  github.com/ivica00/bionz-x-research (PhotonBin 6MP, Classic Chrome)\n\n"
      + "ISP look kit (LogC3, S-Log2, Black & White): voxivoid\n"
      + "  github.com/voxivoid/a6000-qemu\n\n"
      + "Sony-PMCA-RE by ma1co, used to install this app.";

    private TextView[] rows;
    private TextView out;
    private ScrollView scroll;
    private int sel;
    private volatile boolean busy;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setBackgroundColor(Color.rgb(16, 18, 24));
        LinearLayout menu = new LinearLayout(this);
        menu.setOrientation(LinearLayout.VERTICAL);
        menu.setPadding(16, 16, 16, 16);
        TextView title = new TextView(this);
        title.setText("A6K Mods");
        title.setTextSize(22);
        title.setTextColor(Color.WHITE);
        title.setPadding(0, 0, 0, 12);
        menu.addView(title);
        rows = new TextView[ITEMS.length];
        for (int i = 0; i < ITEMS.length; i++) {
            TextView t = new TextView(this);
            t.setText(ITEMS[i]);
            t.setTextSize(18);
            t.setPadding(12, 8, 12, 8);
            rows[i] = t;
            menu.addView(t);
        }
        TextView hint = new TextView(this);
        hint.setText("\nUp/down: move\nShutter: choose\nMENU: quit\n\nStandalone\nSony IPC installer");
        hint.setTextSize(12);
        hint.setTextColor(Color.GRAY);
        menu.addView(hint);
        root.addView(menu, new LinearLayout.LayoutParams(260, LinearLayout.LayoutParams.MATCH_PARENT));

        scroll = new ScrollView(this);
        out = new TextView(this);
        out.setTypeface(Typeface.MONOSPACE);
        out.setTextSize(11);
        out.setTextColor(Color.rgb(200, 220, 200));
        out.setPadding(8, 16, 8, 16);
        out.setGravity(Gravity.TOP);
        scroll.addView(out);
        root.addView(scroll, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
        setContentView(root);
        paint();
        out.setText("Choose \"Install mods\" after each power-on.\n\n"
                + "Then quit (MENU) and half-press the shutter:\nthe camera comes back from an app in Playback\n"
                + "mode, whose menu does not have the new rows.\n"
                + "MENU > Setup (toolbox) > page 6 then has Look,\nPhotonBin 6MP and PerfFix.\n\n"
                + "Set Look to Off before \"Remove mods\".\nA power cycle also removes everything.");
    }

    private void paint() {
        for (int i = 0; i < rows.length; i++) {
            rows[i].setBackgroundColor(i == sel ? Color.rgb(200, 90, 20) : Color.TRANSPARENT);
            rows[i].setTextColor(i == sel ? Color.WHITE : Color.rgb(210, 210, 210));
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int sc = e.getScanCode();
        if (e.getAction() != KeyEvent.ACTION_DOWN) {
            return sc == SC_UP || sc == SC_DOWN || sc == SC_S2 || sc == SC_AEL || super.dispatchKeyEvent(e);
        }
        if (sc == SC_UP) { sel = (sel + rows.length - 1) % rows.length; paint(); return true; }
        if (sc == SC_DOWN) { sel = (sel + 1) % rows.length; paint(); return true; }
        if (sc == SC_MENU || sc == SC_MENU2) { finish(); return true; }
        if (sc == SC_S2 || sc == SC_AEL) { choose(); return true; }
        return super.dispatchKeyEvent(e);
    }

    private void choose() {
        if (CMDS[sel] == null) { finish(); return; }
        if ("about".equals(CMDS[sel])) { out.setText(CREDITS); return; }
        if (busy) return;
        busy = true;
        out.setText("Running \"" + ITEMS[sel] + "\" ...\n");
        new Thread(new Job(this, CMDS[sel])).start();
    }

    void done(final String text) {
        runOnUiThread(new Show(this, text));
    }

    void show(String text) {
        out.setText(text);
        scroll.fullScroll(ScrollView.FOCUS_UP);
        busy = false;
    }

    /** Copies assets/a6kmods into the app files folder and makes it executable. */
    File installer() throws Exception {
        File f = new File(getFilesDir(), "a6kmods");
        InputStream in = getAssets().open("a6kmods");
        File tmp = new File(getFilesDir(), "a6kmods.tmp");
        OutputStream o = new FileOutputStream(tmp);
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
        o.close();
        in.close();
        if (!tmp.renameTo(f)) throw new Exception("cannot place " + f);
        f.setExecutable(true, false);
        f.setReadable(true, false);
        return f;
    }

    /** Run via Sony's privileged shell; collect output in an app-owned file. */
    String runInstaller(File installer, String cmd) throws Exception {
        if (!"install".equals(cmd) && !"status".equals(cmd) && !"revert".equals(cmd))
            throw new java.io.IOException("Unsupported installer command");
        File result = new File(getFilesDir(), "result-" + System.nanoTime());
        new FileOutputStream(result).close();
        if (!result.setWritable(true, false)) throw new java.io.IOException("Cannot prepare result file");
        String path = "/android" + installer.getAbsolutePath();
        String output = "/android" + result.getAbsolutePath();
        try {
            nativeExec("'" + path + "' " + cmd + " >'" + output + "' 2>&1; echo A6KEXIT=$? >>'" + output + "'");
            long until = android.os.SystemClock.elapsedRealtime() + 180000;
            while (android.os.SystemClock.elapsedRealtime() < until) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                InputStream in = new FileInputStream(result);
                try {
                    byte[] buf = new byte[4096]; int n;
                    while ((n = in.read(buf)) != -1) bytes.write(buf, 0, n);
                } finally { in.close(); }
                String text = bytes.toString("UTF-8");
                int marker = text.lastIndexOf("A6KEXIT=");
                if (marker >= 0 && text.indexOf('\n', marker) >= 0) {
                    String exit = text.substring(marker + 8).trim();
                    return text.substring(0, marker) + ("0".equals(exit) ? "" : "\nInstaller failed (exit " + exit + ").");
                }
                Thread.sleep(100);
            }
            throw new java.io.IOException("Installer timed out; its completion is unknown. Check Status before retrying.");
        } finally { result.delete(); }
    }

    /** Background job: unpack the installer, run it, hand the output to the UI thread. */
    static final class Job implements Runnable {
        private final ModsActivity a;
        private final String cmd;
        Job(ModsActivity a, String cmd) { this.a = a; this.cmd = cmd; }
        public void run() {
            String text;
            try {
                File f = a.installer();
                text = a.runInstaller(f, cmd);
                if (text.trim().length() == 0) text = "(no output)";
            } catch (Throwable t) {
                text = "Error: " + t;
            }
            a.done(text);
        }
    }

    static final class Show implements Runnable {
        private final ModsActivity a;
        private final String text;
        Show(ModsActivity a, String text) { this.a = a; this.text = text; }
        public void run() { a.show(text); }
    }
}
