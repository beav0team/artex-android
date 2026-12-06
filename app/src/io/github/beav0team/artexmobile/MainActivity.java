package io.github.beav0team.artexmobile;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.app.DownloadManager;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.SslErrorHandler;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebBackForwardList;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

/**
 * ARTEX Mobile — a WebView shell around a self-hosted ARTEX instance.
 *
 * Deliberate choices:
 *  - No AndroidX, no Gradle dependencies: the whole app is a handful of Java
 *    files plus resources, so it builds with aapt2/javac/d8 in seconds and the
 *    APK stays tiny.
 *  - The server URL is a preference, not a build constant: a self-hosted
 *    instance lives wherever its owner put it.
 *  - The ARTEX console is the product. This activity only adds the native
 *    chrome around it: onboarding, toolbar, progress, error state, uploads and
 *    downloads.
 *  - Cleartext HTTP is allowed (documented in the manifest): a LAN instance on
 *    http://host:8787 is the normal case.
 *  - SSL errors are NOT silently ignored. If the instance uses a self-signed
 *    certificate, the user is asked once and the decision is remembered.
 */
public class MainActivity extends Activity {

    private static final String PREFS = "artex";
    private static final String KEY_URL = "server_url";
    private static final String KEY_TRUST = "trust_self_signed";
    private static final String STATE_WEB = "web_state";

    private static final int REQ_FILE = 1001;
    private static final int REQ_STORAGE = 1002;

    private static final String VERSION = "0.2.0";
    private static final String GITHUB = "https://github.com/beav0team/artex-android";

    private WebView web;
    private LinearLayout header;
    private TextView titleView;
    private TextView subtitleView;
    private ImageButton backButton;
    private ImageButton reloadButton;
    private ImageButton moreButton;
    private ProgressBar progress;
    private FrameLayout loading;
    private TextView loadingLabel;
    private SetupView setup;
    private ErrorView errorView;

    private String baseUrl;
    private boolean trustSelfSigned;
    private boolean hasContent;
    private boolean pageLoading;
    private boolean firstRunSetup;
    private ValueCallback<Uri[]> pendingFileCallback;
    private long lastBackPress;

    // A download waiting for the storage permission on Android 8/9.
    private String pendingDownloadUrl;
    private String pendingDownloadName;
    private String pendingDownloadUserAgent;

    // ---------------------------------------------------------------- lifecycle

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);

        baseUrl = prefs().getString(KEY_URL, null);
        trustSelfSigned = prefs().getBoolean(KEY_TRUST, false);

        View root = buildUi();
        setContentView(root);
        applyChrome();
        applyInsets(root);
        configureWebView();

        boolean deepLinked = applyDeepLink(getIntent());
        Bundle webState = state == null ? null : state.getBundle(STATE_WEB);

        if (deepLinked) {
            load();
        } else if (baseUrl == null || baseUrl.trim().isEmpty()) {
            showSetup(true);
        } else if (webState != null) {
            WebBackForwardList restored = web.restoreState(webState);
            if (restored == null || restored.getSize() == 0) {
                load();
            } else {
                hasContent = true;
                hideLoading();
                setLoading(false);
                updateNavigation();
                updateChrome();
            }
        } else {
            load();
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (applyDeepLink(intent)) {
            hideError();
            hideSetup();
            header.setVisibility(View.VISIBLE);
            hasContent = false;
            load();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) {
            web.onResume();
        }
    }

    @Override
    protected void onPause() {
        if (web != null) {
            web.onPause();
        }
        CookieManager.getInstance().flush();
        super.onPause();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        if (web != null) {
            Bundle webState = new Bundle();
            web.saveState(webState);
            outState.putBundle(STATE_WEB, webState);
        }
        super.onSaveInstanceState(outState);
    }

    @Override
    protected void onDestroy() {
        if (web != null) {
            ViewGroup parent = (ViewGroup) web.getParent();
            if (parent != null) {
                parent.removeView(web);
            }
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

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_STORAGE || pendingDownloadUrl == null) {
            return;
        }
        boolean granted = grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        String url = pendingDownloadUrl;
        String name = pendingDownloadName;
        String userAgent = pendingDownloadUserAgent;
        pendingDownloadUrl = null;
        pendingDownloadName = null;
        pendingDownloadUserAgent = null;

        if (granted) {
            enqueueDownload(url, userAgent, name);
        } else {
            toast(getString(R.string.storage_denied));
            openExternally(Uri.parse(url));
        }
    }

    // ------------------------------------------------------------------- build

    private View buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Ui.BG);

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        root.addView(column, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        header = buildHeader();
        column.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setIndeterminate(false);
        progress.setProgressTintList(ColorStateList.valueOf(Ui.ACCENT));
        progress.setBackgroundColor(Ui.SURFACE_ALT);
        progress.setVisibility(View.GONE);
        column.addView(progress, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(2, dp(2))));

        FrameLayout content = new FrameLayout(this);
        column.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        web = new WebView(this);
        web.setBackgroundColor(Ui.BG);
        content.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        loading = buildLoading();
        content.addView(loading, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        errorView = new ErrorView(this, new ErrorView.Listener() {
            @Override
            public void onRetry() {
                load();
            }

            @Override
            public void onChangeServer() {
                showSetup(false);
            }
        });
        errorView.setVisibility(View.GONE);
        content.addView(errorView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setup = new SetupView(this, new SetupView.Listener() {
            @Override
            public void onConnect(String rawAddress) {
                String url = normalize(rawAddress);
                if (url == null) {
                    setup.showError(getString(R.string.bad_url));
                    return;
                }
                saveUrl(url);
                hideSetup();
                hasContent = false;
                load();
            }

            @Override
            public void onCancel() {
                hideSetup();
            }
        });
        setup.setVisibility(View.GONE);
        content.addView(setup, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        return root;
    }

    private LinearLayout buildHeader() {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setBackgroundColor(Ui.BG);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), 0, dp(4), 0);
        header.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(58)));

        backButton = iconButton(R.drawable.ic_arrow_back, getString(R.string.back), v -> {
            if (web != null && web.canGoBack()) {
                web.goBack();
            }
        });
        backButton.setVisibility(View.INVISIBLE);
        row.addView(backButton);

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setGravity(Gravity.CENTER_VERTICAL);
        titles.setPadding(dp(6), 0, dp(6), 0);

        titleView = Ui.text(this, getString(R.string.app_name), 16f, Ui.TEXT, true);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(titleView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        subtitleView = Ui.text(this, "", 11f, Ui.MUTED, false);
        subtitleView.setSingleLine(true);
        subtitleView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams subtitleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subtitleLp.topMargin = dp(1);
        titles.addView(subtitleView, subtitleLp);

        row.addView(titles, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        reloadButton = iconButton(R.drawable.ic_refresh, getString(R.string.menu_reload), v -> {
            if (pageLoading) {
                web.stopLoading();
                setLoading(false);
                hideLoading();
            } else {
                load();
            }
        });
        row.addView(reloadButton);

        moreButton = iconButton(R.drawable.ic_more_vert, getString(R.string.more),
                v -> showMenu());
        row.addView(moreButton);

        View divider = new View(this);
        divider.setBackgroundColor(Ui.BORDER);
        header.addView(divider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1));
        return header;
    }

    private FrameLayout buildLoading() {
        FrameLayout overlay = new FrameLayout(this);
        overlay.setBackgroundColor(Ui.BG);
        overlay.setClickable(true);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView logo = Ui.logo(this, 58, 27);
        box.addView(logo, new LinearLayout.LayoutParams(dp(58), dp(58)));

        ProgressBar spinner = new ProgressBar(this);
        spinner.setIndeterminate(true);
        spinner.setIndeterminateTintList(ColorStateList.valueOf(Ui.ACCENT));
        LinearLayout.LayoutParams spinnerLp = new LinearLayout.LayoutParams(dp(30), dp(30));
        spinnerLp.topMargin = dp(26);
        box.addView(spinner, spinnerLp);

        loadingLabel = Ui.text(this, "", 13f, Ui.MUTED, false);
        LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        labelLp.topMargin = dp(12);
        box.addView(loadingLabel, labelLp);

        overlay.addView(box, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));
        return overlay;
    }

    private ImageButton iconButton(int icon, String description, View.OnClickListener click) {
        ImageButton button = new ImageButton(this);
        button.setImageResource(icon);
        button.setContentDescription(description);
        button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        button.setImageTintList(ColorStateList.valueOf(Ui.MUTED));
        int pad = dp(11);
        button.setPadding(pad, pad, pad, pad);
        button.setBackground(Ui.circleRipple(this));
        button.setOnClickListener(click);
        button.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(44)));
        return button;
    }

    // ------------------------------------------------------------------ webview

    private void configureWebView() {
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setUserAgentString(s.getUserAgentString() + " ArtexMobile/" + VERSION);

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
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                if (url == null || (!url.startsWith("http://") && !url.startsWith("https://"))) {
                    return;
                }
                hideError();
                setLoading(true);
                if (!hasContent) {
                    showLoading(url);
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                hasContent = true;
                setLoading(false);
                hideLoading();
                updateNavigation();
                if (errorView.getVisibility() != View.VISIBLE) {
                    updateChrome(view.getTitle());
                }
                CookieManager.getInstance().flush();
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
                updateNavigation();
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request,
                                        WebResourceError error) {
                if (request == null || !request.isForMainFrame()) {
                    return;
                }
                Uri uri = request.getUrl();
                if (uri == null || uri.getScheme() == null
                        || (!uri.getScheme().equals("http")
                        && !uri.getScheme().equals("https"))) {
                    return;
                }
                String detail = error == null ? ""
                        : String.valueOf(error.getDescription())
                        + " (" + error.getErrorCode() + ")";
                showError(hostOf(baseUrl), detail);
            }

            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest request,
                                            WebResourceResponse errorResponse) {
                if (request == null || !request.isForMainFrame() || errorResponse == null) {
                    return;
                }
                if (errorResponse.getStatusCode() < 500) {
                    return;
                }
                showError(hostOf(baseUrl), "HTTP " + errorResponse.getStatusCode() + " "
                        + errorResponse.getReasonPhrase());
            }

            @Override
            public void onReceivedSslError(WebView view, final SslErrorHandler handler,
                                           SslError error) {
                if (trustSelfSigned) {
                    handler.proceed();
                    return;
                }
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle(R.string.cert_title)
                        .setMessage(getString(R.string.cert_message, hostOf(baseUrl)))
                        .setPositiveButton(R.string.cert_continue, (d, w) -> {
                            trustSelfSigned = true;
                            prefs().edit().putBoolean(KEY_TRUST, true).apply();
                            handler.proceed();
                        })
                        .setNegativeButton(android.R.string.cancel, (d, w) -> {
                            handler.cancel();
                            showError(hostOf(baseUrl), getString(R.string.cert_title));
                        })
                        .setCancelable(false)
                        .show();
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (!pageLoading) {
                    return;
                }
                progress.setProgress(newProgress);
                progress.setVisibility(newProgress >= 100 ? View.GONE : View.VISIBLE);
            }

            @Override
            public void onReceivedTitle(WebView view, String title) {
                if (errorView.getVisibility() == View.VISIBLE) {
                    return;
                }
                if (title != null && !title.trim().isEmpty()
                        && !"about:blank".equals(title)) {
                    titleView.setText(title);
                }
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                            FileChooserParams params) {
                if (pendingFileCallback != null) {
                    pendingFileCallback.onReceiveValue(null);
                }
                pendingFileCallback = callback;

                boolean multiple = params != null
                        && params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE;
                Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
                pick.addCategory(Intent.CATEGORY_OPENABLE);
                pick.setType(acceptType(params));
                if (multiple) {
                    pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                }
                try {
                    startActivityForResult(
                            Intent.createChooser(pick, getString(R.string.choose_file)), REQ_FILE);
                } catch (Exception e) {
                    pendingFileCallback = null;
                    return false;
                }
                return true;
            }
        });

        // Evidence exports and task archives land in DownloadManager, keeping
        // the session cookie so the server does not answer 401.
        web.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String userAgent, String contentDisposition,
                                        String mimeType, long contentLength) {
                if (url == null) {
                    return;
                }
                if (url.startsWith("blob:") || url.startsWith("data:")) {
                    openExternally(Uri.parse(url));
                    return;
                }
                String name = URLUtil.guessFileName(url, contentDisposition, mimeType);
                requestDownload(url, userAgent, name);
            }
        });
    }

    private String acceptType(WebChromeClient.FileChooserParams params) {
        if (params != null) {
            String[] accept = params.getAcceptTypes();
            if (accept != null) {
                for (String type : accept) {
                    if (type == null) {
                        continue;
                    }
                    for (String candidate : type.split(",")) {
                        String trimmed = candidate.trim();
                        if (trimmed.contains("/")) {
                            return trimmed;
                        }
                    }
                }
            }
        }
        return "*/*";
    }

    // ---------------------------------------------------------------- downloads

    private void requestDownload(String url, String userAgent, String name) {
        if (Build.VERSION.SDK_INT < 29
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            pendingDownloadUrl = url;
            pendingDownloadName = name;
            pendingDownloadUserAgent = userAgent;
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE},
                    REQ_STORAGE);
            return;
        }
        enqueueDownload(url, userAgent, name);
    }

    private void enqueueDownload(String url, String userAgent, String name) {
        try {
            DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url));
            if (userAgent != null) {
                request.addRequestHeader("User-Agent", userAgent);
            }
            String cookie = CookieManager.getInstance().getCookie(url);
            if (cookie != null) {
                request.addRequestHeader("Cookie", cookie);
            }
            request.setTitle(name);
            request.setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name);

            DownloadManager manager =
                    (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
            if (manager != null) {
                manager.enqueue(request);
                toast(getString(R.string.download_started, name));
                return;
            }
        } catch (Exception ignored) {
            // fall through to the browser
        }
        openExternally(Uri.parse(url));
    }

    // --------------------------------------------------------------- navigation

    private void load() {
        if (baseUrl == null || baseUrl.trim().isEmpty()) {
            showSetup(true);
            return;
        }
        hideError();
        if (setup.getVisibility() == View.VISIBLE) {
            hideSetup();
        }
        titleView.setText(R.string.app_name);
        updateChrome();
        setLoading(true);
        if (!hasContent) {
            showLoading(baseUrl);
        }
        web.setVisibility(View.VISIBLE);
        web.loadUrl(baseUrl);
    }

    private void updateNavigation() {
        if (backButton == null || web == null) {
            return;
        }
        backButton.setVisibility(web.canGoBack() ? View.VISIBLE : View.INVISIBLE);
    }

    private void updateChrome() {
        CharSequence title = titleView.getText();
        if (title == null || title.length() == 0) {
            titleView.setText(R.string.app_name);
        }
        subtitleView.setText(baseUrl == null || baseUrl.trim().isEmpty()
                ? getString(R.string.not_connected)
                : hostOf(baseUrl));
    }

    private void updateChrome(CharSequence pageTitle) {
        if (pageTitle != null) {
            String value = pageTitle.toString().trim();
            if (!value.isEmpty() && !"about:blank".equals(value)) {
                titleView.setText(value);
            }
        }
        updateChrome();
    }

    private void showLoading(String url) {
        loading.animate().cancel();
        loading.setAlpha(1f);
        loadingLabel.setText(getString(R.string.connecting_to, hostOf(url)));
        loading.setVisibility(View.VISIBLE);
        loading.bringToFront();
    }

    private void hideLoading() {
        if (loading.getVisibility() != View.VISIBLE) {
            return;
        }
        loading.animate().cancel();
        loading.animate().alpha(0f).setDuration(160).withEndAction(() -> {
            loading.setVisibility(View.GONE);
            loading.setAlpha(1f);
        }).start();
    }

    private void setLoading(boolean value) {
        if (pageLoading == value) {
            return;
        }
        pageLoading = value;
        if (value) {
            progress.setProgress(0);
            progress.setVisibility(View.VISIBLE);
            reloadButton.setImageResource(R.drawable.ic_close);
            reloadButton.setContentDescription(getString(R.string.stop));
        } else {
            progress.setVisibility(View.GONE);
            progress.setProgress(0);
            reloadButton.setImageResource(R.drawable.ic_refresh);
            reloadButton.setContentDescription(getString(R.string.menu_reload));
        }
    }

    private void showError(String host, String detail) {
        hideLoading();
        setLoading(false);
        titleView.setText(R.string.app_name);
        updateChrome();
        errorView.show(host, detail);
        errorView.setVisibility(View.VISIBLE);
        errorView.bringToFront();
    }

    private void hideError() {
        errorView.setVisibility(View.GONE);
    }

    private void showSetup(boolean firstRun) {
        firstRunSetup = firstRun;
        setup.setAllowCancel(!firstRun);
        setup.setUrl(baseUrl);
        setup.showError(null);
        header.setVisibility(firstRun ? View.GONE : View.VISIBLE);
        errorView.setVisibility(View.GONE);
        loading.animate().cancel();
        loading.setAlpha(1f);
        loading.setVisibility(View.GONE);
        if (firstRun) {
            progress.setVisibility(View.GONE);
            setLoading(false);
        }
        setup.setVisibility(View.VISIBLE);
        setup.bringToFront();
        setup.focusInput(!firstRun);
    }

    private void hideSetup() {
        setup.setVisibility(View.GONE);
        header.setVisibility(View.VISIBLE);
        hideKeyboard();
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
        if (uri == null) {
            return;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, uri));
        } catch (Exception e) {
            toast(getString(R.string.no_app_for_link));
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (setup != null && setup.getVisibility() == View.VISIBLE) {
            if (firstRunSetup) {
                finish();
            } else {
                hideSetup();
            }
            return;
        }
        if (errorView != null && errorView.getVisibility() == View.VISIBLE) {
            if (web != null && web.canGoBack()) {
                hideError();
                web.goBack();
            } else {
                finish();
            }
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

    // --------------------------------------------------------------------- menu

    private void showMenu() {
        PopupMenu popup = new PopupMenu(this, moreButton);
        popup.getMenu().add(0, 1, 0, R.string.menu_reload);
        popup.getMenu().add(0, 2, 1, R.string.menu_server);
        popup.getMenu().add(0, 3, 2, R.string.menu_browser);
        popup.getMenu().add(0, 4, 3, R.string.menu_about);
        popup.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1:
                    load();
                    return true;
                case 2:
                    showSetup(false);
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
                    return false;
            }
        });
        popup.show();
    }

    private void showAbout() {
        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(24), dp(26), dp(24), dp(22));
        card.setBackground(Ui.roundedStroke(this, Ui.SURFACE, Ui.BORDER, 24));

        TextView logo = Ui.logo(this, 52, 24);
        card.addView(logo, new LinearLayout.LayoutParams(dp(52), dp(52)));

        TextView title = Ui.text(this, getString(R.string.about_title), 21f, Ui.TEXT, true);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleLp.topMargin = dp(18);
        card.addView(title, titleLp);

        TextView version = Ui.text(this, getString(R.string.about_version),
                12f, Ui.MUTED, false);
        version.setLetterSpacing(0.04f);
        LinearLayout.LayoutParams versionLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        versionLp.topMargin = dp(4);
        card.addView(version, versionLp);

        TextView body = Ui.text(this, getString(R.string.about_text), 13.5f, Ui.MUTED, false);
        body.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bodyLp.topMargin = dp(16);
        card.addView(body, bodyLp);

        TextView github = Ui.button(this, getString(R.string.about_github), false);
        github.setOnClickListener(v -> {
            dialog.dismiss();
            openExternally(Uri.parse(GITHUB));
        });
        LinearLayout.LayoutParams githubLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        githubLp.topMargin = dp(22);
        card.addView(github, githubLp);

        TextView close = Ui.button(this, getString(R.string.close), true);
        close.setOnClickListener(v -> dialog.dismiss());
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(50));
        closeLp.topMargin = dp(10);
        card.addView(close, closeLp);

        dialog.setContentView(card);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.6f);
        }
        dialog.show();
        if (window != null) {
            DisplayMetrics metrics = getResources().getDisplayMetrics();
            int width = Math.min(metrics.widthPixels - dp(48), dp(400));
            window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    // ------------------------------------------------------------------ helpers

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
        try {
            Uri uri = Uri.parse(v);
            String host = uri.getHost();
            if (host == null || host.isEmpty() || host.contains(" ")) {
                return null;
            }
        } catch (Exception e) {
            return null;
        }
        return v;
    }

    private String hostOf(String url) {
        if (url == null) {
            return "";
        }
        try {
            Uri uri = Uri.parse(url);
            String host = uri.getHost();
            if (host == null || host.isEmpty()) {
                return url;
            }
            int port = uri.getPort();
            return port == -1 ? host : host + ":" + port;
        } catch (Exception e) {
            return url;
        }
    }

    private boolean applyDeepLink(Intent intent) {
        if (intent == null) {
            return false;
        }
        String extra = intent.getStringExtra("artex_url");
        if (extra == null || extra.trim().isEmpty()) {
            return false;
        }
        String url = normalize(extra);
        if (url == null) {
            return false;
        }
        saveUrl(url);
        return true;
    }

    private void applyChrome() {
        Window window = getWindow();
        if (Build.VERSION.SDK_INT >= 30) {
            window.setStatusBarColor(Color.TRANSPARENT);
            window.setNavigationBarColor(Color.TRANSPARENT);
        } else {
            window.setStatusBarColor(Ui.BG);
            window.setNavigationBarColor(Ui.BG);
        }
        View decor = window.getDecorView();
        int flags = decor.getSystemUiVisibility();
        flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        decor.setSystemUiVisibility(flags);
    }

    private void applyInsets(View root) {
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            Api30.applyInsets(root);
        }
    }

    private void hideKeyboard() {
        InputMethodManager imm =
                (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        View focused = getCurrentFocus();
        if (imm != null && focused != null) {
            imm.hideSoftInputFromWindow(focused.getWindowToken(), 0);
        }
    }

    private int dp(int value) {
        return Ui.dp(this, value);
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }

    /** Kept in its own class so API 26/29 never resolve API 30 types. */
    private static final class Api30 {
        static void applyInsets(View root) {
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars()
                                | WindowInsets.Type.displayCutout()
                                | WindowInsets.Type.ime());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
            root.requestApplyInsets();
        }
    }
}
