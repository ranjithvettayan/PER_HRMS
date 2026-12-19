package com.personalhrms.app;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.KeyguardManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Personal HRMS v1.4
 * - Double-back to exit (standard Android pattern)
 * - Bottom nav clears system navigation bar (native inset injection)
 * - Hardware acceleration + WebView lifecycle for smooth, lag-free UI
 * - Lock: OFF by default, blank first, single prompt
 * - Payslip shared as real PDF
 */
public class MainActivity extends Activity {

    private static final int REQUEST_CONFIRM = 421;
    private static final int REQUEST_SAVE_DOC = 422;   // Save/backup (Drive, local, etc.)
    private static final int REQUEST_PICK_DOC = 423;   // Open/restore (Drive, local, etc.)
    private String pendingSaveName;
    private String pendingSaveContent;
    private String pendingSaveMime;
    private static final String PREFS = "hrms_prefs";
    private static final String KEY_LOCK_ENABLED = "lock_enabled";
    private static final String TAG = "HRMS";

    private WebView web;
    private View brandView;
    private boolean contentShown = false;
    private boolean pageLoaded = false;

    private boolean lockEnabled = false;
    private boolean awaitingUnlock = false;
    private boolean needsUnlock = false;

    private boolean doubleBackToExit = false;
    private final Handler backHandler = new Handler(Looper.getMainLooper());
    private final Runnable resetBack = new Runnable() {
        @Override public void run() { doubleBackToExit = false; }
    };

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            boot();
        } catch (Throwable t) {
            Log.e(TAG, "onCreate failed", t);
            // Last-resort: still show something instead of instant crash
            try {
                TextView err = new TextView(this);
                err.setText("Personal HRMS failed to start.\n\n" + t.getClass().getSimpleName()
                        + ": " + t.getMessage() + "\n\nPlease reinstall the app.");
                err.setTextColor(Color.WHITE);
                err.setGravity(Gravity.CENTER);
                err.setPadding(48, 48, 48, 48);
                err.setBackgroundColor(Color.parseColor("#0F2A4D"));
                setContentView(err);
            } catch (Throwable ignored) { }
        }
    }

    private void boot() {
        SharedPreferences prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        lockEnabled = prefs.getBoolean(KEY_LOCK_ENABLED, false);

        // Show brand FIRST so findViewById(android.R.id.content) is never null
        showBrand(lockEnabled ? 1 : 0);

        web = new WebView(this);
        WebSettings s = web.getSettings();

        // --- Performance (research-backed) ---
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setTextZoom(100);
        s.setBlockNetworkLoads(false);
        s.setLoadsImagesAutomatically(true);
        web.setBackgroundColor(Color.WHITE);
        web.setScrollBarStyle(View.SCROLLBARS_INSIDE_OVERLAY);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);

        final Handler ui = new Handler(Looper.getMainLooper());
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView v, String url) {
                pageLoaded = true;
                ui.post(new Runnable() {
                    @Override public void run() {
                        try {
                            injectSystemInsets();
                            if (!needsUnlock && !awaitingUnlock) showContent();
                        } catch (Throwable t) {
                            Log.e(TAG, "pageFinished", t);
                            needsUnlock = false;
                            awaitingUnlock = false;
                            try { showContent(); } catch (Throwable ignored) { }
                        }
                    }
                });
            }
        });
        web.addJavascriptInterface(new Bridge(), "AndroidBridge");

        // Window bar colors — API 21+, our minSdk is 24
        try {
            Window win = getWindow();
            win.setStatusBarColor(Color.parseColor("#0A1F3A"));
            win.setNavigationBarColor(Color.parseColor("#FFFFFF"));
        } catch (Throwable ignored) { }

        if (lockEnabled) {
            needsUnlock = true;
            requestUnlock();
        }
        web.loadUrl("file:///android_asset/index.html");

        // Inject system-bar sizes into page as CSS vars (safe-area is often 0 in WebView)
        final View content = findViewById(android.R.id.content);
        if (content != null && Build.VERSION.SDK_INT >= 21) {
            try {
                content.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
                    @Override
                    public android.view.WindowInsets onApplyWindowInsets(View v, android.view.WindowInsets insets) {
                        try {
                            int bottom, top, left, right;
                            if (Build.VERSION.SDK_INT >= 30) {
                                bottom = insets.getInsets(android.view.WindowInsets.Type.navigationBars()).bottom;
                                top = insets.getInsets(android.view.WindowInsets.Type.statusBars()).top;
                                left = insets.getInsets(android.view.WindowInsets.Type.systemBars()).left;
                                right = insets.getInsets(android.view.WindowInsets.Type.systemBars()).right;
                            } else {
                                bottom = insets.getSystemWindowInsetBottom();
                                top = insets.getSystemWindowInsetTop();
                                left = insets.getSystemWindowInsetLeft();
                                right = insets.getSystemWindowInsetRight();
                            }
                            injectCssVar("--sys-nav-bottom", bottom + "px");
                            injectCssVar("--sys-nav-top", top + "px");
                            injectCssVar("--sys-nav-left", left + "px");
                            injectCssVar("--sys-nav-right", right + "px");
                        } catch (Throwable ignored) { }
                        return insets;
                    }
                });
            } catch (Throwable ignored) { }
        }
    }

    /**
     * Only re-read window insets — never inject raw navigation_bar_height
     * (that resource is non-zero even when the window already fits above the bar,
     * which would double-pad the bottom nav).
     */
    private void injectSystemInsets() {
        try {
            final View content = findViewById(android.R.id.content);
            if (content != null) {
                content.requestApplyInsets();
            }
        } catch (Throwable ignored) { }
    }

    private void injectCssVar(final String name, final String value) {
        final WebView w = web;
        if (w == null) return;
        final String js = "try{document.documentElement.style.setProperty('" + name + "','" + value + "');}catch(e){}";
        runOnUiThread(new Runnable() {
            @Override public void run() {
                try { w.evaluateJavascript(js, null); } catch (Throwable ignored) { }
            }
        });
    }

    private int getNavHeight() {
        try {
            Resources res = getResources();
            int id = res.getIdentifier("navigation_bar_height", "dimen", "android");
            if (id > 0) return res.getDimensionPixelSize(id);
        } catch (Exception ignored) { }
        return 0;
    }

    private int getStatusBarHeight() {
        try {
            Resources res = getResources();
            int id = res.getIdentifier("status_bar_height", "dimen", "android");
            if (id > 0) return res.getDimensionPixelSize(id);
        } catch (Exception ignored) { }
        return 0;
    }

    @Override
    protected void onResume() {
        super.onResume();
        try {
            if (web != null) {
                web.onResume();
                web.resumeTimers();
            }
            injectSystemInsets();
        } catch (Throwable ignored) { }
        if (lockEnabled && needsUnlock && !awaitingUnlock) {
            try {
                showBrand(1);
                requestUnlock();
            } catch (Throwable ignored) { }
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        try {
            if (web != null) web.onPause();
        } catch (Throwable ignored) { }
        if (lockEnabled && !awaitingUnlock) {
            needsUnlock = true;
        }
    }

    @Override
    protected void onDestroy() {
        backHandler.removeCallbacks(resetBack);
        WebView w = web;
        web = null;
        if (w != null) {
            try {
                w.loadUrl("about:blank");
                w.destroy();
            } catch (Throwable ignored) { }
        }
        super.onDestroy();
    }

    /**
     * Standard Android pattern:
     * 1) If WebView has history → go back one page (tab sub-pages)
     * 2) Else first back → toast "Press back again to exit"
     * 3) Second back within 2s → exit
     */
    @Override
    public void onBackPressed() {
        try {
            if (contentShown && web != null && web.canGoBack()) {
                web.goBack();
                return;
            }
        } catch (Throwable ignored) { }
        if (doubleBackToExit) {
            backHandler.removeCallbacks(resetBack);
            super.onBackPressed();
            return;
        }
        doubleBackToExit = true;
        Toast.makeText(this, "Press back again to exit", Toast.LENGTH_SHORT).show();
        backHandler.postDelayed(resetBack, 2000);
    }

    // ===== Brand / lock =====
    private void showBrand(int mode) {
        try {
            if (brandView == null) {
                LinearLayout ll = new LinearLayout(this);
                ll.setOrientation(LinearLayout.VERTICAL);
                ll.setGravity(Gravity.CENTER);
                ll.setBackgroundColor(Color.parseColor("#0F2A4D"));

                ImageView icon = new ImageView(this);
                icon.setImageResource(R.mipmap.ic_launcher);
                int size = (int) (88 * getResources().getDisplayMetrics().density);
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(size, size);
                ilp.bottomMargin = (int) (20 * getResources().getDisplayMetrics().density);
                icon.setLayoutParams(ilp);
                ll.addView(icon);

                TextView title = new TextView(this);
                title.setText("Personal HRMS");
                title.setTextColor(Color.WHITE);
                title.setTextSize(24);
                title.setTypeface(Typeface.DEFAULT_BOLD);
                title.setGravity(Gravity.CENTER);
                ll.addView(title);

                TextView sub = new TextView(this);
                sub.setTextColor(Color.parseColor("#93A4BD"));
                sub.setTextSize(14);
                sub.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                sp.topMargin = (int) (10 * getResources().getDisplayMetrics().density);
                sub.setLayoutParams(sp);
                ll.addView(sub);

                brandView = ll;
            }
            TextView sub = (TextView) ((LinearLayout) brandView).getChildAt(2);
            sub.setText(mode == 1 ? "Unlock to continue" : "Loading…");
            contentShown = false;
            setContentView(brandView);
        } catch (Throwable t) {
            Log.e(TAG, "showBrand", t);
            // Minimal fallback brand
            try {
                LinearLayout ll = new LinearLayout(this);
                ll.setOrientation(LinearLayout.VERTICAL);
                ll.setGravity(Gravity.CENTER);
                ll.setBackgroundColor(Color.parseColor("#0F2A4D"));
                TextView title = new TextView(this);
                title.setText("Personal HRMS");
                title.setTextColor(Color.WHITE);
                title.setTextSize(22);
                ll.addView(title);
                brandView = ll;
                setContentView(ll);
            } catch (Throwable ignored) { }
        }
    }

    private void requestUnlock() {
        if (awaitingUnlock) return;
        try {
            KeyguardManager km = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
            if (km == null) { needsUnlock = false; if (pageLoaded) showContent(); return; }
            Intent intent = km.createConfirmDeviceCredentialIntent(
                    getString(R.string.lock_title),
                    getString(R.string.lock_subtitle));
            if (intent != null) {
                awaitingUnlock = true;
                startActivityForResult(intent, REQUEST_CONFIRM);
            } else {
                needsUnlock = false;
                if (pageLoaded) showContent();
            }
        } catch (Throwable e) {
            Log.e(TAG, "requestUnlock", e);
            needsUnlock = false;
            if (pageLoaded) showContent();
        }
    }

    private void showContent() {
        if (!contentShown && web != null) {
            try {
                setContentView(web);
                contentShown = true;
                injectSystemInsets();
            } catch (Throwable t) {
                Log.e(TAG, "showContent", t);
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_CONFIRM) {
            awaitingUnlock = false;
            if (resultCode == RESULT_OK) {
                needsUnlock = false;
                if (pageLoaded) showContent();
            } else {
                finish();
            }
        } else if (requestCode == REQUEST_SAVE_DOC && resultCode == RESULT_OK
                && data != null && data.getData() != null) {
            // Write backup content to the chosen location (Google Drive / phone storage)
            android.net.Uri uri = data.getData();
            try {
                OutputStream os = getContentResolver().openOutputStream(uri);
                if (os != null) {
                    os.write((pendingSaveContent != null ? pendingSaveContent : "")
                            .getBytes(StandardCharsets.UTF_8));
                    os.close();
                }
                Toast.makeText(MainActivity.this, "Backup saved", Toast.LENGTH_SHORT).show();
                final String u = uri.toString();
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        try {
                            web.evaluateJavascript(
                                    "try{window.__onDriveSaved&&window.__onDriveSaved("
                                            + org.json.JSONObject.quote(u) + ");}catch(e){}", null);
                        } catch (Throwable ignored) { }
                    }
                });
            } catch (Exception e) {
                Toast.makeText(MainActivity.this, "Save failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
            pendingSaveContent = null;
        } else if (requestCode == REQUEST_PICK_DOC && resultCode == RESULT_OK
                && data != null && data.getData() != null) {
            // Read a backup file (Google Drive / local) and hand it to the app
            android.net.Uri uri = data.getData();
            StringBuilder sb = new StringBuilder();
            try {
                java.io.InputStream in = getContentResolver().openInputStream(uri);
                if (in != null) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) sb.append(new String(buf, 0, n, StandardCharsets.UTF_8));
                    in.close();
                }
                final String content = sb.toString();
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        try {
                            web.evaluateJavascript(
                                    "try{window.__onDriveImport&&window.__onDriveImport("
                                            + org.json.JSONObject.quote(content) + ");}catch(e){}", null);
                        } catch (Throwable ignored) { }
                    }
                });
            } catch (Exception e) {
                Toast.makeText(MainActivity.this, "Could not read file: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        }
    }

    // ===================== JavaScript Bridge =====================
    public class Bridge {

        @JavascriptInterface public String getPlatform() { return "android"; }
        @JavascriptInterface public boolean isLockEnabled() { return lockEnabled; }

        /** System document picker — user chooses Google Drive / phone storage to SAVE backup. */
        @JavascriptInterface
        public void saveToDrive(final String name, final String content, final String mime) {
            pendingSaveContent = content;
            final String n = (name != null && !name.isEmpty()) ? name : "personal-hrms-backup.json";
            final String m = (mime != null && !mime.isEmpty()) ? mime : "application/json";
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    try {
                        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                        i.addCategory(Intent.CATEGORY_OPENABLE);
                        i.setType(m);
                        i.putExtra(Intent.EXTRA_TITLE, n);
                        startActivityForResult(i, REQUEST_SAVE_DOC);
                    } catch (Exception e) {
                        toast("No file picker found");
                    }
                }
            });
        }

        /** System document picker — user picks a backup file from Google Drive / storage to RESTORE. */
        @JavascriptInterface
        public void pickFromDrive() {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    try {
                        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                        i.addCategory(Intent.CATEGORY_OPENABLE);
                        i.setType("*/*");
                        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                                "application/json", "text/json", "text/plain",
                                "text/csv", "application/octet-stream"});
                        startActivityForResult(i, REQUEST_PICK_DOC);
                    } catch (Exception e) {
                        toast("No file picker found");
                    }
                }
            });
        }

        @JavascriptInterface
        public void setLockEnabled(boolean enabled) {
            lockEnabled = enabled;
            getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putBoolean(KEY_LOCK_ENABLED, enabled).apply();
            if (!enabled) {
                needsUnlock = false;
                awaitingUnlock = false;
                runOnUiThread(new Runnable() {
                    @Override public void run() { if (pageLoaded) showContent(); }
                });
            }
        }

        @JavascriptInterface
        public void lockNow() {
            if (!lockEnabled) return;
            needsUnlock = true;
            awaitingUnlock = false;
            runOnUiThread(new Runnable() {
                @Override public void run() { showBrand(1); requestUnlock(); }
            });
        }

        @JavascriptInterface
        public void toast(final String msg) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show();
                }
            });
        }

        @JavascriptInterface
        public String sharePayslipPdf(String json) {
            try {
                JSONObject o = new JSONObject(json);
                File pdf = buildPayslipPdf(o);
                Uri uri = Uri.parse("content://" + getPackageName() + ".share/" + pdf.getName());
                Intent i = new Intent(Intent.ACTION_SEND);
                i.setType("application/pdf");
                i.putExtra(Intent.EXTRA_STREAM, uri);
                i.putExtra(Intent.EXTRA_SUBJECT, pdf.getName());
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                i.setClipData(ClipData.newUri(getContentResolver(), pdf.getName(), uri));
                startActivity(Intent.createChooser(i, "Share payslip PDF"));
                return "ok";
            } catch (Exception e) {
                return "error:" + e.getMessage();
            }
        }

        private File buildPayslipPdf(JSONObject o) throws Exception {
            File dir = new File(getExternalFilesDir(null), "share");
            if (!dir.exists()) dir.mkdirs();
            String fname = "Payslip_" + o.optString("empId", "EMP") + "_" + o.optString("month", "") + ".pdf";
            File out = new File(dir, fname);

            int W = 595, H = 842, M = 40;
            android.graphics.pdf.PdfDocument doc = new android.graphics.pdf.PdfDocument();
            android.graphics.pdf.PdfDocument.PageInfo info =
                    new android.graphics.pdf.PdfDocument.PageInfo.Builder(W, H, 1).create();
            android.graphics.pdf.PdfDocument.Page page = doc.startPage(info);
            Canvas c = page.getCanvas();
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            float y;

            p.setColor(Color.parseColor("#0F2A4D"));
            c.drawRect(0, 0, W, 78, p);
            p.setColor(Color.WHITE);
            p.setTypeface(Typeface.DEFAULT_BOLD);
            p.setTextSize(22);
            c.drawText("SALARY SLIP", M, 38, p);
            p.setTextSize(12);
            p.setTypeface(Typeface.DEFAULT);
            p.setColor(Color.parseColor("#A8C4E8"));
            c.drawText(o.optString("month", "") + "  ·  Personal HRMS", M, 58, p);

            y = 108;
            p.setColor(Color.parseColor("#0F172A"));
            p.setTypeface(Typeface.DEFAULT_BOLD);
            p.setTextSize(16);
            c.drawText(o.optString("name", ""), M, y, p);
            p.setTypeface(Typeface.DEFAULT);
            p.setTextSize(11);
            p.setColor(Color.parseColor("#64748B"));
            String role = o.optString("empId", "") + "  ·  " + o.optString("dept", "")
                    + (o.optString("desig", "").isEmpty() ? "" : "  ·  " + o.optString("desig", ""));
            c.drawText(role, M, y + 16, p);

            y += 44;
            String[][] left = {
                    {"Date of joining", o.optString("doj", "—")},
                    {"PAN", o.optString("pan", "—")},
                    {"UAN", o.optString("uan", "—")}
            };
            String[][] right = {
                    {"Bank A/C", o.optString("bank", "—")},
                    {"IFSC", o.optString("ifsc", "—")},
                    {"Pay period", o.optString("month", "—")}
            };
            float colR = W / 2f + 10;
            for (int i = 0; i < 3; i++) {
                p.setColor(Color.parseColor("#94A3B8"));
                c.drawText(left[i][0], M, y + i * 18, p);
                p.setColor(Color.parseColor("#0F172A"));
                c.drawText(left[i][1], M + 110, y + i * 18, p);
                p.setColor(Color.parseColor("#94A3B8"));
                c.drawText(right[i][0], colR, y + i * 18, p);
                p.setColor(Color.parseColor("#0F172A"));
                c.drawText(right[i][1], colR + 90, y + i * 18, p);
            }

            y += 70;
            p.setColor(Color.parseColor("#EFF6FF"));
            c.drawRoundRect(new RectF(M, y - 16, W - M, y + 30), 8, 8, p);
            p.setColor(Color.parseColor("#1E40AF"));
            p.setTypeface(Typeface.DEFAULT_BOLD);
            p.setTextSize(11);
            c.drawText("Working days: " + o.optInt("working") +
                    "    Present: " + o.optInt("present") +
                    "    LOP: " + o.optInt("lop"), M + 14, y + 6, p);
            p.setTypeface(Typeface.DEFAULT);

            y += 54;
            float col2 = W / 2f + 8;
            p.setTypeface(Typeface.DEFAULT_BOLD);
            p.setTextSize(12);
            p.setColor(Color.parseColor("#0F2A4D"));
            c.drawText("EARNINGS", M, y, p);
            c.drawText("DEDUCTIONS", col2, y, p);
            p.setTypeface(Typeface.DEFAULT);

            float y1 = y + 20, y2 = y + 20;
            JSONArray earn = o.optJSONArray("earnings");
            JSONArray ded = o.optJSONArray("deductions");
            p.setTextSize(11f);

            if (earn != null) {
                for (int i = 0; i < earn.length(); i++) {
                    JSONArray row = earn.getJSONArray(i);
                    p.setColor(Color.parseColor("#334155"));
                    c.drawText(row.getString(0), M, y1, p);
                    p.setColor(Color.parseColor("#0F172A"));
                    String amt = "Rs " + String.format(java.util.Locale.US, "%,.2f", row.getDouble(1));
                    c.drawText(amt, W / 2f - 16 - p.measureText(amt), y1, p);
                    y1 += 17;
                }
                p.setTypeface(Typeface.DEFAULT_BOLD);
                p.setColor(Color.parseColor("#0F2A4D"));
                c.drawText("Gross", M, y1 + 6, p);
                String g = "Rs " + String.format(java.util.Locale.US, "%,.2f", o.optDouble("gross"));
                c.drawText(g, W / 2f - 16 - p.measureText(g), y1 + 6, p);
                p.setTypeface(Typeface.DEFAULT);
                p.setColor(Color.parseColor("#64748B"));
                c.drawText("LOP deduction", M, y1 + 23, p);
                String ld = "- Rs " + String.format(java.util.Locale.US, "%,.2f", o.optDouble("lopDed"));
                c.drawText(ld, W / 2f - 16 - p.measureText(ld), y1 + 23, p);
                p.setTypeface(Typeface.DEFAULT_BOLD);
                p.setColor(Color.parseColor("#0F2A4D"));
                c.drawText("Gross earned", M, y1 + 42, p);
                String ge = "Rs " + String.format(java.util.Locale.US, "%,.2f", o.optDouble("grossEarned"));
                c.drawText(ge, W / 2f - 16 - p.measureText(ge), y1 + 42, p);
                p.setTypeface(Typeface.DEFAULT);
            }
            if (ded != null) {
                for (int i = 0; i < ded.length(); i++) {
                    JSONArray row = ded.getJSONArray(i);
                    p.setColor(Color.parseColor("#334155"));
                    c.drawText(row.getString(0), col2, y2, p);
                    p.setColor(Color.parseColor("#0F172A"));
                    String amt = "Rs " + String.format(java.util.Locale.US, "%,.2f", row.getDouble(1));
                    c.drawText(amt, W - M - p.measureText(amt), y2, p);
                    y2 += 17;
                }
                p.setTypeface(Typeface.DEFAULT_BOLD);
                p.setColor(Color.parseColor("#0F2A4D"));
                c.drawText("Total deductions", col2, y2 + 6, p);
                String td = "Rs " + String.format(java.util.Locale.US, "%,.2f", o.optDouble("totalDed"));
                c.drawText(td, W - M - p.measureText(td), y2 + 6, p);
                p.setTypeface(Typeface.DEFAULT);
            }

            float netY = Math.max(y1, y2) + 50;
            p.setColor(Color.parseColor("#0F2A4D"));
            c.drawRoundRect(new RectF(M, netY, W - M, netY + 64), 12, 12, p);
            p.setColor(Color.parseColor("#A8C4E8"));
            p.setTextSize(11);
            p.setTypeface(Typeface.DEFAULT_BOLD);
            c.drawText("NET SALARY PAYABLE", M + 18, netY + 26, p);
            p.setColor(Color.WHITE);
            p.setTextSize(24);
            String net = "Rs " + String.format(java.util.Locale.US, "%,.2f", o.optDouble("netPay"));
            c.drawText(net, M + 18, netY + 52, p);

            p.setColor(Color.parseColor("#94A3B8"));
            p.setTextSize(9);
            p.setTypeface(Typeface.DEFAULT);
            c.drawText("Generated by Personal HRMS  ·  " +
                    new java.text.SimpleDateFormat("dd MMM yyyy", java.util.Locale.US)
                            .format(new java.util.Date()), M, H - 30, p);

            doc.finishPage(page);
            FileOutputStream fos = new FileOutputStream(out);
            doc.writeTo(fos);
            fos.close();
            doc.close();
            return out;
        }

        @JavascriptInterface
        public String saveFile(String name, String content, String mime) {
            try {
                if (name == null || name.isEmpty()) name = "export.txt";
                if (mime == null || mime.isEmpty()) mime = "application/octet-stream";
                byte[] bytes = content.getBytes(StandardCharsets.UTF_8);

                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                    values.put(MediaStore.MediaColumns.MIME_TYPE, mime);
                    values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                            Environment.DIRECTORY_DOWNLOADS + "/PersonalHRMS");
                    values.put(MediaStore.MediaColumns.IS_PENDING, 1);
                    Uri uri = getContentResolver().insert(
                            MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                    if (uri != null) {
                        OutputStream os = getContentResolver().openOutputStream(uri);
                        if (os != null) { os.write(bytes); os.close(); }
                        values.clear();
                        values.put(MediaStore.MediaColumns.IS_PENDING, 0);
                        getContentResolver().update(uri, values, null, null);
                        return "saved:" + name;
                    }
                } else {
                    File dir = new File(Environment.getExternalStoragePublicDirectory(
                            Environment.DIRECTORY_DOWNLOADS), "PersonalHRMS");
                    if (!dir.exists()) dir.mkdirs();
                    File out = new File(dir, name);
                    FileOutputStream fos = new FileOutputStream(out);
                    fos.write(bytes);
                    fos.close();
                    android.media.MediaScannerConnection.scanFile(
                            MainActivity.this, new String[]{out.getAbsolutePath()}, null, null);
                    return "saved:" + name;
                }
                return "error:could not save";
            } catch (Exception e) {
                return "error:" + e.getMessage();
            }
        }

        @JavascriptInterface
        public void shareText(String title, String text) {
            try {
                Intent i = new Intent(Intent.ACTION_SEND);
                i.setType("text/plain");
                i.putExtra(Intent.EXTRA_SUBJECT, title != null ? title : "Personal HRMS");
                i.putExtra(Intent.EXTRA_TEXT, text != null ? text : "");
                startActivity(Intent.createChooser(i, "Share via"));
            } catch (Exception e) { toast("No share app found"); }
        }

        @JavascriptInterface
        public void shareToWhatsApp(String text) {
            try {
                Intent i = new Intent(Intent.ACTION_SEND);
                i.setType("text/plain");
                i.setPackage("com.whatsapp");
                i.putExtra(Intent.EXTRA_TEXT, text != null ? text : "");
                startActivity(i);
            } catch (Exception e) { shareText("WhatsApp", text); }
        }

        @JavascriptInterface
        public void shareToSms(String text) {
            try {
                Intent i = new Intent(Intent.ACTION_SENDTO);
                i.setData(Uri.parse("smsto:"));
                i.putExtra("sms_body", text != null ? text : "");
                startActivity(i);
            } catch (Exception e) { shareText("SMS", text); }
        }

        @JavascriptInterface
        public void shareEmail(String subject, String body) {
            try {
                Intent i = new Intent(Intent.ACTION_SEND);
                i.setType("message/rfc822");
                i.putExtra(Intent.EXTRA_SUBJECT, subject != null ? subject : "Personal HRMS");
                i.putExtra(Intent.EXTRA_TEXT, body != null ? body : "");
                startActivity(Intent.createChooser(i, "Send email via"));
            } catch (Exception e) { shareText(subject, body); }
        }

        @JavascriptInterface
        public void shareFile(String name, String content, String mime) {
            try {
                if (name == null || name.isEmpty()) name = "export.txt";
                if (mime == null || mime.isEmpty()) mime = "text/plain";
                File dir = new File(getExternalFilesDir(null), "share");
                if (!dir.exists()) dir.mkdirs();
                File out = new File(dir, name);
                FileOutputStream fos = new FileOutputStream(out);
                fos.write(content.getBytes(StandardCharsets.UTF_8));
                fos.close();

                Uri uri = Uri.parse("content://" + getPackageName() + ".share/" + name);
                Intent i = new Intent(Intent.ACTION_SEND);
                i.setType(mime);
                i.putExtra(Intent.EXTRA_STREAM, uri);
                i.putExtra(Intent.EXTRA_SUBJECT, name);
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                i.setClipData(ClipData.newUri(getContentResolver(), name, uri));
                startActivity(Intent.createChooser(i, "Share " + name));
            } catch (Exception e) { toast("Share failed: " + e.getMessage()); }
        }

        @JavascriptInterface
        public void copyText(String text) {
            try {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("HRMS", text != null ? text : ""));
                    toast("Copied");
                }
            } catch (Exception ignored) { }
        }
    }
}
