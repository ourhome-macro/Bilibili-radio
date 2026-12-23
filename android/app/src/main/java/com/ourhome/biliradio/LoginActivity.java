package com.ourhome.biliradio;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

public final class LoginActivity extends Activity {
    private static final String LOGIN = "https://passport.bilibili.com/h5-app/passport/login?gourl=https%3A%2F%2Fm.bilibili.com%2F";
    private WebView web;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        Ui ui = new Ui(this);
        LinearLayout root = ui.root();
        LinearLayout bar = ui.row();
        ui.pad(bar, 6, 6);
        bar.addView(ui.button("关闭", Ui.INK, Ui.PAPER, this::finish));
        TextView domain = ui.text("passport.bilibili.com", 14, Ui.INK, true);
        bar.addView(domain, Ui.stretch());
        bar.addView(ui.button("刷新", Ui.INK, Ui.PAPER, () -> web.loadUrl(LOGIN)));
        bar.addView(ui.button("完成", Ui.WHITE, Ui.INK, this::complete));
        root.addView(bar);
        TextView note = ui.text("仅在 B 站官方网页操作，登录后点「完成」。可用方式以该页为准。", 13, Ui.MUTED, false);
        note.setMaxLines(3);
        ui.pad(note, 16, 8);
        root.addView(note);
        web = new WebView(this);
        root.addView(web, Ui.remaining());
        WebSettings settings = web.getSettings();
        settings.setAllowContentAccess(false);
        settings.setAllowFileAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, false);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                if (isFinishing()) return;
                if (!BiliData.loginPage(url)) {
                    view.stopLoading();
                    Toast.makeText(LoginActivity.this, "已阻止非官方页面跳转", Toast.LENGTH_SHORT).show();
                    finish();
                    return;
                }
                domain.setText(BiliData.host(url));
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString();
                if (!request.isForMainFrame()) return !"https".equals(request.getUrl().getScheme());
                return !BiliData.loginPage(url);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (isFinishing() || !BiliData.loginPage(url)) return;
                if (!BiliData.host(url).equals("passport.bilibili.com") && BiliApi.hasSession()) complete();
            }
        });
        web.loadUrl(LOGIN);
    }

    private void complete() {
        if (!BiliApi.hasSession()) {
            Toast.makeText(this, "还未检测到登录，请先在官方页完成验证", Toast.LENGTH_SHORT).show();
            return;
        }
        CookieManager.getInstance().flush();
        setResult(RESULT_OK);
        finish();
    }

    @Override
    protected void onDestroy() {
        web.stopLoading();
        ((LinearLayout) web.getParent()).removeView(web);
        web.destroy();
        super.onDestroy();
    }
}
