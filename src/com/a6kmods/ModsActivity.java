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
import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * A6K Mods: installs, checks and removes the ILCE-6000 3.21 Mods menu (Look, PhotonBin 6MP,
 * PerfFix test row) without a computer.
 *
 * The app itself has no root. It unpacks the bundled native installer (assets/a6kmods) into its
 * files folder and runs it through OpenMemories-Tweak's root telnet service on 127.0.0.1:23, so
 * Telnet must be switched on in Tweak. Everything the installer does is RAM-only.
 *
 * Keys (scan codes as in a6k-gba): up/down move, shutter or AEL chooses, MENU quits. The centre
 * button is not used: on a camera it also reaches the camera's own UI.
 */
public class ModsActivity extends Activity {
    static final int SC_UP = 103, SC_DOWN = 108, SC_S2 = 518, SC_AEL = 532, SC_MENU = 514, SC_MENU2 = 229;
    static final String[] ITEMS = { "Install mods", "Status", "Remove mods", "About", "Quit" };
    static final String[] CMDS = { "install", "status", "revert", "about", null };

    static final String CREDITS =
        "A6K Mods credits\n\n"
      + "Root shell service: OpenMemories-Tweak by ma1co (MIT, 2016)\n"
      + "  github.com/ma1co/OpenMemories-Tweak\n"
      + "  The installer uses the telnet service this app already needs.\n\n"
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
        hint.setText("\nUp/down: move\nShutter: choose\nMENU: quit\n\nNeeds Telnet on\nin OpenMemories-Tweak");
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

    /** Copies assets/a6kmods into the app's files folder (once per app version) and makes it executable. */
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

    /** Runs one shell command in Tweak's root telnet shell and returns its output. */
    static String telnet(String command) throws Exception {
        Socket s = new Socket();
        s.connect(new InetSocketAddress("127.0.0.1", 23), 3000);
        s.setSoTimeout(500);
        InputStream in = s.getInputStream();
        OutputStream o = s.getOutputStream();
        StringBuilder sb = new StringBuilder();
        long until = System.currentTimeMillis() + 700;            // banner and prompt
        while (System.currentTimeMillis() < until) read(in, o, sb);
        sb.setLength(0);
        o.write(("echo @@B''EGIN; " + command + "; echo @@E''ND=$?; exit\r\n").getBytes("US-ASCII"));
        o.flush();
        until = System.currentTimeMillis() + 180000;
        while (System.currentTimeMillis() < until) {
            if (!read(in, o, sb)) break;
            if (sb.indexOf("@@END=") >= 0 && sb.indexOf("\n", sb.indexOf("@@END=")) >= 0) break;
        }
        s.close();
        String t = sb.toString().replace("\r", "");
        int b = t.indexOf("@@BEGIN\n");
        int e = t.indexOf("@@END=");
        if (b >= 0) t = t.substring(b + 8);
        if (e >= 0) {
            int e2 = t.indexOf("@@END=");
            t = t.substring(0, e2);
        }
        return t;
    }

    /** Reads what is there (answering telnet option requests with "won't/don't"); false on end of stream. */
    private static boolean read(InputStream in, OutputStream o, StringBuilder sb) throws Exception {
        byte[] buf = new byte[4096];
        int n;
        try { n = in.read(buf); } catch (java.net.SocketTimeoutException e) { return true; }
        if (n < 0) return false;
        for (int i = 0; i < n; i++) {
            int c = buf[i] & 0xff;
            if (c == 255 && i + 2 < n) {                               // IAC
                int cmd = buf[i + 1] & 0xff, opt = buf[i + 2] & 0xff;
                if (cmd == 253) o.write(new byte[] { (byte) 255, (byte) 252, (byte) opt });   // DO -> WON'T
                else if (cmd == 251) o.write(new byte[] { (byte) 255, (byte) 254, (byte) opt }); // WILL -> DON'T
                i += 2;
                continue;
            }
            if (c >= 32 || c == '\n' || c == '\r' || c == '\t') sb.append((char) c);
        }
        return true;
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
                // Tweak's telnet shell runs in the real root, where Android's root is /android
                String path = "/android" + f.getAbsolutePath();
                text = telnet("chmod 755 " + path + "; " + path + " " + cmd);
                if (text.trim().length() == 0) text = "(no output)";
            } catch (java.net.ConnectException e) {
                text = "Cannot reach the telnet service on this camera.\n\n"
                     + "Open OpenMemories: Tweak > Developer and switch on Telnet,\nthen try again.";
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
