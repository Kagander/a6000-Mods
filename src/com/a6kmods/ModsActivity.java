package com.a6kmods;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.Html;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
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
 * The screen follows the camera's own menus: pure black, square edges, no gradients except the
 * bottom help band, and the palette sampled from the firmware's own screens.
 *
 * Keys (scan codes as in a6k-gba): up/down move, shutter or AEL chooses, MENU quits. The centre
 * button is not used: on a camera it also reaches the camera's own UI.
 */
public class ModsActivity extends Activity {
    static { System.loadLibrary("a6kshell"); }
    private static native void nativeExec(String command) throws java.io.IOException;

    static final int SC_UP = 103, SC_DOWN = 108, SC_S2 = 518, SC_AEL = 532, SC_MENU = 514, SC_MENU2 = 229;
    static final String[] ITEMS = { "Install mods", "Status", "Remove mods", "About", "Quit" };
    static final String[] CMDS  = { "install", "status", "revert", "about", null };
    static final String[] TITLE = { "Install mods", "Status", "Remove mods", "About", "" };

    /* measured from the camera's own MENU: Application tab, "Application List" selected */
    static final int BLACK   = Color.rgb(0x00, 0x00, 0x00);
    static final int TEXT    = Color.rgb(0xdd, 0xdd, 0xdd);
    static final int DIM     = Color.rgb(0xaa, 0xaa, 0xaa);
    static final int FAINT   = Color.rgb(0x77, 0x77, 0x77);
    static final int SEP     = Color.rgb(0x22, 0x22, 0x22);   /* row separators, tab band */
    static final int ACTIVE  = Color.rgb(0x55, 0x55, 0x55);   /* the band's active tab */
    /* the selected row: a rust gradient darkening downwards, under a bright top edge */
    static final int SEL_TOP = Color.rgb(0xdd, 0x77, 0x00);
    static final int SEL_1   = Color.rgb(0xaa, 0x44, 0x00);
    static final int SEL_2   = Color.rgb(0x99, 0x33, 0x00);
    static final int SEL_3   = Color.rgb(0x77, 0x22, 0x00);

    static final String CREDITS =
        "<b>SHELL API</b><br>OpenMemories-Tweak by ma1co (MIT, 2016)<br>"
      + "github.com/ma1co/OpenMemories-Tweak<br><br>"
      + "<b>NATIVE CODE</b><br>OpenMemories-Platform by ma1co (MIT)<br>"
      + "github.com/ma1co/OpenMemories-Platform<br>"
      + "The Sony IPC shell bridge is adapted from its api/shell.c.<br><br>"
      + "<b>MODS</b><br>bionz-x-research by ivica00 (MIT)<br>"
      + "github.com/ivica00/bionz-x-research<br>PhotonBin 6MP, Classic Chrome, the Mods menu design.<br><br>"
      + "<b>ISP LOOKS</b><br>voxivoid, github.com/voxivoid/a6000-qemu<br>LogC3, S-Log2, Black &amp; White.<br><br>"
      + "<b>INSTALLED WITH</b><br>Sony-PMCA-RE by ma1co.";

    static final String GUIDE =
        "<b>POWER-ON</b><br>Choose \"Install mods\" after each power-on.<br><br>"
      + "<b>POST-INSTALL</b><br>Quit with MENU, then half-press the shutter: the camera "
      + "returns in Playback mode.<br><br>"
      + "<b>CONFIRM</b><br>MENU &gt; Setup (toolbox) &gt; page 6.<br><br>"
      + "<b>UNINSTALL</b><br>Set Look to OFF first. A power cycle also clears everything.";

    private TextView[] rows;
    private View[] cells, tops;
    private TextView out, paneTitle, state;
    private ScrollView scroll;
    private int sel;
    private String running;
    private volatile boolean busy;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BLACK);

        root.addView(header(), wide());

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.addView(list(), new LinearLayout.LayoutParams(272, LinearLayout.LayoutParams.MATCH_PARENT));
        body.addView(rule(1, LinearLayout.LayoutParams.MATCH_PARENT));
        body.addView(pane(), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
        root.addView(body, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        root.addView(helpBar(), wide());
        setContentView(root);
        paint();
        showGuide();
    }

    private LinearLayout.LayoutParams wide() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                                             LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    /** The title on the camera's own dark band, the way its menu tabs sit. */
    private View header() {
        LinearLayout h = new LinearLayout(this);
        h.setOrientation(LinearLayout.VERTICAL);

        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.BOTTOM);
        line.setBackgroundColor(SEP);
        line.setPadding(16, 8, 16, 9);
        TextView a = text("\u03b1", 27, TEXT, Typeface.SERIF, Typeface.NORMAL);
        a.setPadding(0, 0, 4, 0);
        line.addView(a);
        line.addView(text("6000 Mods", 24, TEXT, Typeface.SANS_SERIF, Typeface.NORMAL));
        TextView right = text("ILCE-6000  3.21", 12, DIM, Typeface.SANS_SERIF, Typeface.NORMAL);
        right.setGravity(Gravity.RIGHT | Gravity.BOTTOM);
        right.setPadding(0, 0, 2, 5);
        line.addView(right, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        h.addView(line, wide());
        View edge = new View(this);
        edge.setBackgroundColor(ACTIVE);
        h.addView(edge, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1));
        return h;
    }

    /** The command list: full-width rows separated by hairlines, as the camera draws its menu. */
    private View list() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);

        rows = new TextView[ITEMS.length];
        cells = new View[ITEMS.length];
        tops = new View[ITEMS.length];
        for (int i = 0; i < ITEMS.length; i++) {
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            View top = new View(this);
            cell.addView(top, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 2));
            TextView t = text(ITEMS[i], 22, TEXT, Typeface.SANS_SERIF, Typeface.NORMAL);
            t.setSingleLine(true);
            t.setPadding(16, 7, 12, 10);
            cell.addView(t, wide());
            rows[i] = t;
            cells[i] = cell;
            tops[i] = top;
            l.addView(cell, wide());
            View sep = new View(this);
            sep.setBackgroundColor(SEP);
            l.addView(sep, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1));
        }
        return l;
    }

    /** The right-hand pane: a section label, a hairline, then the text. */
    private View pane() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(16, 12, 14, 10);

        paneTitle = text("SETUP GUIDE", 13, SEL_TOP, Typeface.SANS_SERIF, Typeface.BOLD);
        p.addView(paneTitle, wide());
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 1);
        rp.topMargin = 6;
        rp.bottomMargin = 9;
        View r = new View(this);
        r.setBackgroundColor(SEP);
        p.addView(r, rp);

        scroll = new ScrollView(this);
        out = new TextView(this);
        out.setTextSize(12);
        out.setTextColor(TEXT);
        out.setLineSpacing(2f, 1f);
        out.setGravity(Gravity.TOP);
        scroll.addView(out);
        p.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        return p;
    }

    /** The bottom help band, in the camera's own style: hairline, dark blue-grey, key hints. */
    private View helpBar() {
        LinearLayout h = new LinearLayout(this);
        h.setOrientation(LinearLayout.VERTICAL);
        h.addView(rule(LinearLayout.LayoutParams.MATCH_PARENT, 1));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(16, 7, 16, 8);
        bar.setBackgroundColor(BLACK);

        state = text("STANDALONE · Sony IPC", 12, FAINT, Typeface.SANS_SERIF, Typeface.NORMAL);
        bar.addView(state, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        bar.addView(hint("▲▼", "Select"));
        bar.addView(key("SHUTTER"));
        bar.addView(pad(text("Enter", 12, TEXT, Typeface.SANS_SERIF, Typeface.NORMAL), 6, 0, 16, 0));
        bar.addView(key("MENU"));
        bar.addView(pad(text("Back", 12, TEXT, Typeface.SANS_SERIF, Typeface.NORMAL), 6, 0, 0, 0));
        h.addView(bar, wide());
        return h;
    }

    private View hint(String glyph, String what) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.addView(text(glyph, 11, TEXT, Typeface.SANS_SERIF, Typeface.NORMAL));
        l.addView(pad(text(what, 12, TEXT, Typeface.SANS_SERIF, Typeface.NORMAL), 6, 0, 16, 0));
        return l;
    }

    /** A key name in a filled light box, exactly as the camera prints MENU in its corner. */
    private View key(String name) {
        TextView k = text(name, 10, BLACK, Typeface.SANS_SERIF, Typeface.NORMAL);
        k.setSingleLine(true);
        k.setPadding(5, 2, 5, 3);
        GradientDrawable g = new GradientDrawable();
        g.setColor(TEXT);
        g.setStroke(1, Color.rgb(0xcc, 0xcc, 0xcc));
        k.setBackgroundDrawable(g);
        return k;
    }

    private TextView text(String s, int size, int colour, Typeface family, int style) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(colour);
        t.setTypeface(Typeface.create(family, style));
        return t;
    }

    private TextView pad(TextView t, int l, int u, int r, int d) {
        t.setPadding(l, u, r, d);
        return t;
    }

    private View rule(int w, int h) {
        View v = new View(this);
        v.setBackgroundColor(SEP);
        v.setLayoutParams(new LinearLayout.LayoutParams(w, h));
        return v;
    }

    /** The camera's selected menu row: rust, darkening downwards. */
    private GradientDrawable selBar() {
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                                    new int[] { SEL_1, SEL_2, SEL_3 });
    }

    private void paint() {
        for (int i = 0; i < rows.length; i++) {
            boolean on = i == sel;
            cells[i].setBackgroundDrawable(on ? selBar() : null);
            tops[i].setBackgroundColor(on ? SEL_TOP : Color.TRANSPARENT);
            rows[i].setTextColor(TEXT);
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
        if ("about".equals(CMDS[sel])) { paneTitle.setText("ABOUT"); html(CREDITS); return; }
        if (busy) return;
        busy = true;
        running = TITLE[sel].toUpperCase();
        paneTitle.setText(running + "  ·  WORKING");
        out.setText("");
        new Thread(new Job(this, CMDS[sel])).start();
    }

    void showGuide() {
        paneTitle.setText("SETUP GUIDE");
        html(GUIDE);
    }

    private void html(String markup) {
        out.setTypeface(Typeface.SANS_SERIF);
        out.setTextSize(12);
        out.setText(Html.fromHtml(markup));
        scroll.fullScroll(ScrollView.FOCUS_UP);
    }

    void done(final String text) {
        runOnUiThread(new Show(this, text));
    }

    /** The installer's own output: monospace, so its columns line up. */
    void show(String body) {
        out.setTypeface(Typeface.MONOSPACE);
        out.setTextSize(11);
        out.setText(body);
        scroll.fullScroll(ScrollView.FOCUS_UP);
        if (busy) {
            boolean ok = body.indexOf("A6KMODS-FAIL") < 0;
            paneTitle.setText(running + (ok ? "  ·  DONE" : "  ·  FAILED"));
            status(body);
            /* install and revert print no state block, so set the line from the result itself */
            if (ok && body.indexOf("A6KMODS-OK installed") >= 0)
                state.setText("MODS ON  ·  LOOK OFF");
            else if (ok && body.indexOf("A6KMODS-OK reverted") >= 0)
                state.setText("MODS OFF  ·  LOOK —");
        }
        busy = false;
    }

    /** Keep the band in step with what the installer just reported. */
    private void status(String body) {
        String mods = value(body, "Mods menu: "), look = value(body, "Look: ");
        if (mods == null && look == null) return;
        if (mods != null) mods = mods.startsWith("installed") ? "ON" : "OFF";
        state.setText("MODS " + (mods == null ? "?" : mods)
                    + "  ·  LOOK " + (look == null || "-".equals(look) ? "—" : look.toUpperCase()));
    }

    private static String value(String body, String key) {
        int i = body.indexOf(key);
        if (i < 0) return null;
        int e = body.indexOf('\n', i);
        String v = (e < 0 ? body.substring(i + key.length()) : body.substring(i + key.length(), e)).trim();
        int p = v.indexOf(" (");
        return p > 0 ? v.substring(0, p) : v;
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
