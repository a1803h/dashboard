package tj.umed.camdiag;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.util.ArrayList;

public class MainActivity extends Activity {

    private TextView logView;
    private ScrollView scroll;
    private Button runBtn, shareBtn;
    private CheckBox cbCapture, cbDex;
    private EditText etSeconds;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ArrayList<File> archives = new ArrayList<>();
    private final StringBuilder logBuf = new StringBuilder();
    private volatile boolean running = false;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        int pad = (int) (12 * getResources().getDisplayMetrics().density);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("CamDiag — диагностика камеры MIUI (root)");
        title.setTextSize(18);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView hint = new TextView(this);
        hint.setText("1) Camera2 API: характеристики и vendor-ключи всех камер\n"
                + "2) root: dumpsys, HAL, конфиги, строки библиотек, dex MiuiCamera\n"
                + "3) съёмка: откроется Камера — сделайте снимки на всех объективах и вернитесь");
        root.addView(hint);

        cbCapture = new CheckBox(this);
        cbCapture.setText("Фаза съёмки (логи + мониторинг NR/EDGE)");
        cbCapture.setChecked(true);
        root.addView(cbCapture);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        TextView sl = new TextView(this);
        sl.setText("Длительность съёмки, сек: ");
        row.addView(sl);
        etSeconds = new EditText(this);
        etSeconds.setInputType(InputType.TYPE_CLASS_NUMBER);
        etSeconds.setText("90");
        etSeconds.setEms(4);
        row.addView(etSeconds);
        root.addView(row);

        cbDex = new CheckBox(this);
        cbDex.setText("Извлечь dex MiuiCamera (второй архив, 10–30 МБ)");
        cbDex.setChecked(true);
        root.addView(cbDex);

        runBtn = new Button(this);
        runBtn.setText("Собрать данные");
        runBtn.setOnClickListener(v -> startRun());
        root.addView(runBtn);

        shareBtn = new Button(this);
        shareBtn.setText("Поделиться архивами");
        shareBtn.setEnabled(false);
        shareBtn.setOnClickListener(v -> share());
        root.addView(shareBtn);

        scroll = new ScrollView(this);
        logView = new TextView(this);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextSize(11);
        logView.setTextIsSelectable(true);
        scroll.addView(logView);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);

        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, 1);
        }
        log("Готово к запуску. Нажмите «Собрать данные».");
    }

    void log(String s) {
        ui.post(() -> {
            logBuf.append(s).append('\n');
            if (logBuf.length() > 300_000) logBuf.delete(0, logBuf.length() - 200_000);
            logView.setText(logBuf);
            scroll.post(() -> scroll.fullScroll(ScrollView.FOCUS_DOWN));
        });
    }

    private void startRun() {
        if (running) return;
        running = true;
        runBtn.setEnabled(false);
        shareBtn.setEnabled(false);
        archives.clear();
        final boolean cap = cbCapture.isChecked();
        final boolean dex = cbDex.isChecked();
        int s;
        try { s = Integer.parseInt(etSeconds.getText().toString().trim()); } catch (Exception e) { s = 90; }
        final int secs = Math.max(20, Math.min(600, s));
        new Thread(() -> {
            try {
                work(cap, dex, secs);
            } catch (Throwable t) {
                log("ОШИБКА: " + t);
            } finally {
                ui.post(() -> {
                    running = false;
                    runBtn.setEnabled(true);
                    shareBtn.setEnabled(!archives.isEmpty());
                });
            }
        }, "camdiag").start();
    }

    private void work(boolean cap, boolean dex, int secs) throws Exception {
        File base = new File(getFilesDir(), "run");
        deleteRec(base);
        base.mkdirs();
        File jdir = new File(base, "java");
        jdir.mkdirs();

        log("== A. Camera2 API ==");
        try {
            new CharDumper(this, jdir, this::log).dumpAll();
        } catch (Throwable t) {
            log("Camera2 ошибка: " + t);
        }

        log("== B. Проверка root ==");
        if (!checkRoot()) {
            log("Root не получен. Разрешите доступ CamDiag в Magisk/KernelSU и запустите снова.");
            return;
        }
        log("Root: OK");

        File script = new File(base, "camdiag.sh");
        copyAsset("camdiag.sh", script);
        File outDir = new File(getFilesDir(), "archives");
        deleteRec(outDir);
        outDir.mkdirs();

        String cmd = "sh " + script.getAbsolutePath()
                + " -t " + secs
                + (cap ? "" : " -n")
                + (dex ? "" : " -d")
                + " -j " + jdir.getAbsolutePath()
                + " -o " + outDir.getAbsolutePath()
                + " -u " + android.os.Process.myUid();

        log("== C. Root-сбор ==");
        ProcessBuilder pb = new ProcessBuilder("su", "-c", cmd);
        pb.redirectErrorStream(true);
        Process p = pb.start();
        p.getOutputStream().close();
        BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
        String line;
        while ((line = r.readLine()) != null) {
            if (line.startsWith("ARCHIVE_APP:")) {
                File f = new File(line.substring("ARCHIVE_APP:".length()).trim());
                if (f.isFile()) archives.add(f);
                continue;
            }
            if (line.startsWith("SAVED:")) {
                log("Сохранено: " + line.substring(6).trim());
                continue;
            }
            log(line);
        }
        int rc = p.waitFor();
        log("Завершено, код " + rc + ". Архивов для отправки: " + archives.size());
        if (!archives.isEmpty()) log("Нажмите «Поделиться архивами» или возьмите файлы из папки Download.");
    }

    private boolean checkRoot() {
        try {
            Process p = new ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start();
            p.getOutputStream().close();
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String out = r.readLine();
            p.waitFor();
            return out != null && out.contains("uid=0");
        } catch (Throwable t) {
            return false;
        }
    }

    private void share() {
        if (archives.isEmpty()) return;
        ArrayList<Uri> uris = new ArrayList<>();
        for (File f : archives) uris.add(ArchiveProvider.uriFor(f.getName()));
        Intent i = new Intent(Intent.ACTION_SEND_MULTIPLE);
        i.setType("application/gzip");
        i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
        ClipData cd = ClipData.newRawUri("camdiag", uris.get(0));
        for (int k = 1; k < uris.size(); k++) cd.addItem(new ClipData.Item(uris.get(k)));
        i.setClipData(cd);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(i, "Отправить архивы"));
    }

    private void copyAsset(String name, File dst) throws Exception {
        try (InputStream in = getAssets().open(name); OutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
        dst.setReadable(true, false);
    }

    private static void deleteRec(File f) {
        if (f == null || !f.exists()) return;
        File[] c = f.listFiles();
        if (c != null) for (File x : c) deleteRec(x);
        f.delete();
    }
}
