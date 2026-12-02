package com.example.keenonremote;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.IBinder;
import java.io.*;
import java.net.*;

public class RobotService extends Service {
    static final int DEFAULT_PORT = 9999;
    static volatile boolean listening = false;   // true เมื่อเปิดพอร์ตรอรับคำสั่งได้แล้ว
    static volatile RobotService owner;
    volatile boolean running = false;
    volatile ServerSocket ss;

    /** พอร์ตที่ตั้งไว้ (เปลี่ยนได้ที่หน้าแรกของแอพ) ค่าเริ่มต้น 9999 */
    static int port(Context c) {
        int p = c.getSharedPreferences("cfg", MODE_PRIVATE).getInt("port", DEFAULT_PORT);
        return (p >= 1024 && p <= 65535) ? p : DEFAULT_PORT;
    }

    @Override public IBinder onBind(Intent i) { return null; }
    @Override public int onStartCommand(Intent i, int f, int id) {
        owner = this;
        if (!running) {
            running = true;
            final int port = port(this);
            new Thread(new Runnable() { public void run() { loop(port); }}).start();
        }
        return START_STICKY;
    }
    @Override public void onDestroy() {
        running = false;
        try { if (ss != null) ss.close(); } catch (Exception ignored) { }
        super.onDestroy();
    }
    void loop(int port) {
        ServerSocket local = null;
        try {
            local = new ServerSocket();
            local.setReuseAddress(true);
            local.bind(new InetSocketAddress(port));
            ss = local;
            if (owner == this) listening = true;
            while (running) {
                final Socket s = local.accept();
                new Thread(new Runnable() { public void run() { handle(s); }}).start();
            }
        } catch (Exception e) {
            // เปิดพอร์ตไม่ได้ (เช่นมีโปรแกรมอื่นใช้อยู่) หรือถูกสั่งปิด
        } finally {
            running = false;
            if (owner == this) listening = false;
            try { if (local != null) local.close(); } catch (Exception ignored) { }
        }
    }
    static String esc(String s) { return s == null ? "" : s.replace("\\", "\\\\").replace("\"", "\\\""); }

    void handle(Socket s) {
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(s.getInputStream(), "UTF-8"));
            String line = r.readLine();
            String h; while ((h = r.readLine()) != null && h.length() > 0) { }
            if (line == null) { s.close(); return; }
            String path = line.split(" ")[1];
            Uri u = Uri.parse("http://x" + path);
            String type = "application/json", body;
            RobotAccessibilityService acc = RobotAccessibilityService.instance;
            String p = u.getPath() == null ? "/" : u.getPath();
            if (p.equals("/go")) {
                String point = u.getQueryParameter("point");   // หลายจุดคั่นด้วย , (T9 สูงสุด 4 จุด)
                String floor = u.getQueryParameter("floor");
                body = acc == null ? "{\"ok\":false,\"msg\":\"Accessibility not enabled\"}"
                    : "{\"ok\":true,\"msg\":\"" + esc(acc.go(this, point, floor)) + "\"}";
            } else if (p.equals("/points")) {
                body = acc == null ? "{\"ok\":false,\"msg\":\"Accessibility not enabled\"}" : acc.points(this);
            } else if (p.equals("/ping")) {
                body = "{\"ok\":true,\"acc\":" + (acc != null) + ",\"mode\":\"" + RobotAccessibilityService.mode
                    + "\",\"max\":" + RobotAccessibilityService.maxPoints()
                    + ",\"name\":\"" + esc(getSharedPreferences("cfg", MODE_PRIVATE).getString("name", "")) + "\"}";
            } else if (p.equals("/return")) {
                body = acc == null ? "{\"ok\":false,\"msg\":\"Accessibility not enabled\"}"
                    : "{\"ok\":true,\"msg\":\"" + esc(acc.goReturn()) + "\"}";
            } else if (p.equals("/setname")) {
                String nm = u.getQueryParameter("name");
                if (nm == null) nm = "";
                nm = nm.trim();
                if (nm.length() > 40) nm = nm.substring(0, 40);
                getSharedPreferences("cfg", MODE_PRIVATE).edit().putString("name", nm).apply();
                body = "{\"ok\":true,\"name\":\"" + esc(nm) + "\"}";
            } else if (p.equals("/status")) {
                body = acc == null ? "{\"ok\":false,\"msg\":\"Accessibility not enabled\"}" : acc.status();
            } else if (p.equals("/ok")) {
                body = acc == null ? "{\"ok\":false,\"msg\":\"Accessibility not enabled\"}"
                    : "{\"ok\":true,\"msg\":\"" + esc(acc.pressOk()) + "\"}";
            } else if (p.equals("/restart")) {
                body = acc == null ? "{\"ok\":false,\"msg\":\"Accessibility not enabled\"}"
                    : "{\"ok\":true,\"msg\":\"" + esc(acc.restart()) + "\"}";
            } else if (p.equals("/log")) {
                type = "text/plain";
                body = acc == null ? "Accessibility not enabled" : acc.logText();
            } else if (p.equals("/dump")) {
                type = "text/plain";
                body = acc == null ? "Accessibility not enabled" : acc.dump();
            } else {
                type = "text/html";
                try {
                    InputStream in = getAssets().open("hub.html");
                    ByteArrayOutputStream bo = new ByteArrayOutputStream();
                    byte[] buf = new byte[4096]; int n;
                    while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                    in.close();
                    body = bo.toString("UTF-8");
                } catch (Exception e) { body = PAGE; }
            }
            byte[] b = body.getBytes("UTF-8");
            OutputStream o = s.getOutputStream();
            o.write(("HTTP/1.1 200 OK\r\nContent-Type: " + type + "; charset=utf-8\r\nContent-Length: " + b.length +
                "\r\nAccess-Control-Allow-Origin: *\r\nConnection: close\r\n\r\n").getBytes());
            o.write(b); o.flush(); s.close();
        } catch (Exception e) { try { s.close(); } catch (Exception ignored) { } }
    }

    static final String PAGE = "<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width'>"
        + "<title>Keenon Remote</title><body style='font-family:sans-serif;margin:30px'>"
        + "<h2>Keenon Remote พร้อมใช้งาน</h2>ใช้หน้า hub.html ในคอมเพื่อสั่งงาน"
        + "<p><a href=/dump>dump หน้าจอ</a> | <a href=/log>บันทึกหน้าจอ</a> | <a href=/points>อ่านรายชื่อจุด</a></p>";
}
