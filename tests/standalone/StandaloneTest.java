package com.a6kmods.test;
import android.app.*;
import android.content.*;
import android.os.Bundle;
import java.io.*;
import java.lang.reflect.*;
public class StandaloneTest extends Instrumentation {
 public void onCreate(Bundle b) { super.onCreate(b); start(); }
 public void onStart() {
  PrintWriter out = null;
  try {
   out = new PrintWriter(new File(getTargetContext().getFilesDir(), "standalone-test.log"));
   out.println("uid=" + android.os.Process.myUid()); out.flush();
   Intent intent = new Intent().setClassName("com.a6kmods", "com.a6kmods.ModsActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
   Activity a = startActivitySync(intent);
   Method unpack = a.getClass().getDeclaredMethod("installer"); unpack.setAccessible(true);
   Method run = a.getClass().getDeclaredMethod("runInstaller", File.class, String.class); run.setAccessible(true);
   File exe = (File)unpack.invoke(a);
   for (String cmd : new String[]{"status", "install", "status", "revert", "status"}) {
    out.println("COMMAND " + cmd); out.flush();
    String result = (String)run.invoke(a, exe, cmd); out.println(result); out.flush();
    if (!result.contains("A6KMODS-OK")) throw new Exception("command failed: " + cmd);
   }
   out.println("PASS");
  } catch (Throwable t) { if (out != null) t.printStackTrace(out); }
  finally { if (out != null) out.close(); finish(0, new Bundle()); }
 }
}
