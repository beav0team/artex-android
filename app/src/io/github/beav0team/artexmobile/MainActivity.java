package io.github.beav0team.artexmobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.SslErrorHandler;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

/**
 * ARTEX Mobile — a WebView shell around a self-hosted ARTEX instance.
 *
 * Deliberate choices:
 *  - No AndroidX, no Gradle dependencies: the whole app is this file plus a
 *    launcher icon, so it builds with aapt2/javac/d8 in a few seconds and the
 *    APK stays tiny.
 *  - The server URL is a preference, not a build constant: a self-hosted
 *    instance lives wherever its owner put it.
 *  - Cleartext HTTP is allowed (documented in the manifest): a LAN instance on
 *    http://host:8787 is the normal case.
 *  - SSL errors are NOT silently ignored. If the instance uses a self-signed
 *    certificate, the user is asked once and the decision is remembered.
 */
public class MainActivity extends Activity {

    private static final String PREFS = "artex";
    private static final String KEY_URL = "server_url";
    private static final String KEY_TRUST = "trust_self_signed";
    private static final int REQ_FILE = 1001;

    private static final int BG = 0xFF0F1115;
    private static final int FG = 0xFFE7E9EE;
    private static final int ACCENT = 0xFF6B34DB;

    private WebView web;
    private ProgressBar progress;
    private LinearLayout errorView;
    private TextView errorText;

    private String baseUrl;
    private boolean trustSelfSigned;
    private ValueCallback<Uri[]> pendingFileCallback;
    private long lastBackPress;

    // ---------------------------------------------------------------- lifecycle

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);

        baseUrl = prefs().getString(KEY_URL, null);
        trustSelfSigned = prefs().getBoolean(KEY_TRUST, false);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(BG);

        web = new WebView(this);
        root.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setIndeterminate(false);
        progress.setProgressTintList(ColorStateList.valueOf(ACCENT));
        FrameLayout.LayoutParams progressLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3));
        progressLp.gravity = Gravity.TOP;
        root.addView(progress, progressLp);

        errorView = buildErrorView();
        root.addView(errorView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(root);
        applyChrome();
        configureWebView();

        // Allow `adb shell am start ... --es artex_url http://host:8787` so the
        // server can be set without typing, and so the app is scriptable.
        Intent intent = getIntent();
        if (intent != null) {
            String extra = intent.getStringExtra("artex_url");
            if (extra != null && !extra.trim().isEmpty()) {
                saveUrl(normalize(extra));
            }
        }

        if (baseUrl == null || baseUrl.trim().isEmpty()) {
            askServer(true);
        } else {
            load();
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        // singleTop + re-launch: without this, `am start --es artex_url …` against
        // an already-running app would be silently ignored.
        String extra = intent == null ? null : intent.getStringExtra("artex_url");
        if (extra != null && !extra.trim().isEmpty()) {
            String value = normalize(extra);
            if (value != null) {
                saveUrl(value);
                load();
            }
        }
    }

    @Override
    protected void onDestroy() {
        if (web != null) {
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != REQ_FILE) {
            super.onActivityResult(requestCode, resultCode, data);
            return;
        }
        Uri[] results = null;
        if (resultCode == RESULT_OK && data != null) {
            ClipData clip = data.getClipData();
            if (clip != null) {
                results = new Uri[clip.getItemCount()];
                for (int i = 0; i < clip.getItemCount(); i++) {
                    results[i] = clip.getItemAt(i).getUri();
                }
            } else if (data.getData() != null) {
                results = new Uri[]{data.getData()};
            }
        }
        if (pendingFileCallback != null) {
            pendingFileCallback.onReceiveValue(results);
            pendingFileCallback = null;
        }
    }

    // ---------------------------------------------------------------- webview

    private void configureWebView() {
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);

        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(web, true);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (isInternal(uri)) {
                    return false; // load inside the app
                }
                openExternally(uri);
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                progress.setVisibility(View.GONE);
                CookieManager.getInstance().flush();
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) {
                    String detail = error == null ? "" : String.valueOf(error.getDescription());
                    showError(detail);
                }
            }

            @Override
            public void onReceivedSslError(WebView view, final SslErrorHandler handler, android.net.http.SslError error) {
                if (trustSelfSigned) {
                    handler.proceed();
                    return;
                }
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle(R.string.cert_title)
                        .setMessage(R.string.cert_message)
                        .setPositiveButton(R.string.cert_continue, (d, w) -> {
                            trustSelfSigned = true;
                            prefs().edit().putBoolean(KEY_TRUST, true).apply();
                            handler.proceed();
                        })
                        .setNegativeButton(R.string.cancel, (d, w) -> {
                            handler.cancel();
                            showError(getString(R.string.cert_title));
                        })
                        .setCancelable(false)
                        .show();
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                progress.setProgress(newProgress);
                progress.setVisibility(newProgress >= 100 ? View.GONE : View.VISIBLE);
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                            FileChooserParams params) {
                if (pendingFileCallback != null) {
                    pendingFileCallback.onReceiveValue(null);
                }
                pendingFileCallback = callback;

                boolean multiple = params != null && params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE;
                Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
                pick.addCategory(Intent.CATEGORY_OPENABLE);
                pick.setType("*/*");
                pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple);
                try {
                    startActivityForResult(Intent.createChooser(pick, getString(R.string.choose_file)), REQ_FILE);
                } catch (Exception e) {
                    pendingFileCallback = null;
                    return false;
                }
                return true;
            }
        });

        // Evidence exports and task archives land in DownloadManager, keeping the
        // session cookie so the server does not answer 401.
        web.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String userAgent, String contentDisposition,
                                        String mimeType, long contentLength) {
                try {
                    DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
                    req.addRequestHeader("User-Agent", userAgent);
                    String cookie = CookieManager.getInstance().getCookie(url);
                    if (cookie != null) {
                        req.addRequestHeader("Cookie", cookie);
                    }
                    req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                    String name = android.webkit.URLUtil.guessFileName(url, contentDisposition, mimeType);
                    req.setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_DOWNLOADS, name);
                    DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
                    if (dm != null) {
                        dm.enqueue(req);
                        toast("Downloading " + name);
                        return;
                    }
                } catch (Exception ignored) {
                    // fall through to the browser
                }
                openExternally(Uri.parse(url));
            }
        });
    }

    // ---------------------------------------------------------------- navigation

    private void load() {
        errorView.setVisibility(View.GONE);
        web.setVisibility(View.VISIBLE);
        progress.setVisibility(View.VISIBLE);
        progress.setProgress(0);
        web.loadUrl(baseUrl);
    }

    private boolean isInternal(Uri uri) {
        if (uri == null || baseUrl == null) {
            return false;
        }
        String scheme = uri.getScheme();
        if (scheme == null) {
            return false;
        }
        if (!scheme.equals("http") && !scheme.equals("https")) {
            return false;
        }
        Uri base = Uri.parse(baseUrl);
        String a = uri.getHost();
        String b = base.getHost();
        return a != null && a.equalsIgnoreCase(b) && uri.getPort() == base.getPort();
    }

    private void openExternally(Uri uri) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, uri));
        } catch (Exception e) {
            toast("No app can open " + uri);
        }
    }

    @Override
    public void onBackPressed() {
        if (errorView.getVisibility() == View.VISIBLE) {
            finish();
            return;
        }
        if (web != null && web.canGoBack()) {
            web.goBack();
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastBackPress < 2000) {
            super.onBackPressed();
        } else {
            lastBackPress = now;
            toast(getString(R.string.back_exit));
        }
    }

    // ---------------------------------------------------------------- menu

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(Menu.NONE, 1, 0, R.string.menu_reload)
                .setIcon(android.R.drawable.ic_menu_rotate)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
        menu.add(Menu.NONE, 2, 1, R.string.menu_server)
                .setIcon(android.R.drawable.ic_menu_preferences)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        menu.add(Menu.NONE, 3, 2, R.string.menu_browser)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        menu.add(Menu.NONE, 4, 3, R.string.menu_about)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
            case 1:
                load();
                return true;
            case 2:
                askServer(false);
                return true;
            case 3:
                if (baseUrl != null) {
                    openExternally(Uri.parse(baseUrl));
                }
                return true;
            case 4:
                showAbout();
                return true;
            default:
                return super.onOptionsItemSelected(item);
        }
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            onBackPressed();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    // ---------------------------------------------------------------- dialogs

    private void askServer(final boolean firstRun) {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setSingleLine(true);
        input.setHint(R.string.server_hint);
        input.setText(baseUrl == null ? "" : baseUrl);
        input.setSelection(input.getText().length());

        // An AlertDialog does not pad a custom view, so without this the field
        // runs edge to edge and looks broken.
        FrameLayout holder = new FrameLayout(this);
        int side = dp(20);
        holder.setPadding(side, dp(8), side, 0);
        holder.addView(input, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(R.string.server_title)
                .setMessage(R.string.server_message)
                .setView(holder)
                .setPositiveButton(R.string.connect, null) // replaced in onShow
                .setCancelable(!firstRun);
        if (!firstRun) {
            b.setNegativeButton(R.string.cancel, null);
        }

        final AlertDialog dialog = b.create();

        // A positive button dismisses the dialog no matter what, which on first
        // run left the user staring at a blank screen after a typo. Validate
        // first, dismiss only on success, and keep the keyboard up.
        dialog.setOnShowListener(d -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                String value = normalize(input.getText().toString());
                if (value == null) {
                    input.setError(getString(R.string.bad_url));
                    input.requestFocus();
                    return;
                }
                saveUrl(value);
                dialog.dismiss();
                load();
            });
            input.requestFocus();
            if (dialog.getWindow() != null) {
                dialog.getWindow().setSoftInputMode(
                        WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
            }
        });
        dialog.show();
    }

    private void showAbout() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.about_title)
                .setMessage(R.string.about_text)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    // ---------------------------------------------------------------- helpers

    private SharedPreferences prefs() {
        return getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    private void saveUrl(String url) {
        baseUrl = url;
        prefs().edit().putString(KEY_URL, url).apply();
    }

    /** Accepts "host:8787" too — people type that. Returns null when unusable. */
    private String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        String v = raw.trim();
        if (v.isEmpty()) {
            return null;
        }
        if (!v.startsWith("http://") && !v.startsWith("https://")) {
            v = "http://" + v;
        }
        while (v.endsWith("/")) {
            v = v.substring(0, v.length() - 1);
        }
        Uri uri = Uri.parse(v);
        if (uri.getHost() == null || uri.getHost().isEmpty()) {
            return null;
        }
        return v;
    }

    private LinearLayout buildErrorView() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(32), dp(32), dp(32), dp(32));
        box.setBackgroundColor(BG);
        box.setVisibility(View.GONE);

        TextView title = new TextView(this);
        title.setText(R.string.error_title);
        title.setTextColor(FG);
        title.setTextSize(20f);
        box.addView(title);

        errorText = new TextView(this);
        errorText.setTextColor(0xFF9AA4B2);
        errorText.setTextSize(13f);
        errorText.setGravity(Gravity.CENTER);
        errorText.setPadding(0, dp(8), 0, dp(24));
        box.addView(errorText);

        Button retry = new Button(this);
        retry.setText(R.string.retry);
        retry.setOnClickListener(v -> load());
        box.addView(retry);

        Button change = new Button(this);
        change.setText(R.string.change_server);
        change.setOnClickListener(v -> {
            if (baseUrl != null) {
                web.loadUrl("about:blank");
            }
            askServer(false);
        });
        box.addView(change);

        return box;
    }

    private void showError(String detail) {
        progress.setVisibility(View.GONE);
        errorText.setText(detail == null ? "" : detail);
        errorView.setVisibility(View.VISIBLE);
        web.setVisibility(View.INVISIBLE);
    }

    private void applyChrome() {
        Window w = getWindow();
        w.setStatusBarColor(Color.parseColor("#0B0D11"));
        w.setNavigationBarColor(Color.parseColor("#0B0D11"));
        if (getActionBar() != null) {
            getActionBar().setTitle(R.string.app_name);
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }
}
