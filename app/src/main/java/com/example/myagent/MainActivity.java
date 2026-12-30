package com.example.myagent;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.widget.Toast;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import android.app.Dialog;
import android.os.Bundle;
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;

public class MainActivity extends Activity {
    private static final String PORTAL = "https://dopagent.indiapost.gov.in/corp/AuthenticationController?FORMSGROUP_ID__=AuthenticationFG&__START_TRAN_FLAG__=Y&__FG_BUTTONS__=LOAD&ACTION.LOAD=Y&AuthenticationFG.LOGIN_FLAG=3&BANK_ID=DOP&AGENT_FLAG=Y";
    private Dialog portal;
    private int step = 0;
    private String csv;
    private WebView web;
    private String report; // reference number to download from Reports
    private String total = "";
    private String fix;
    private android.net.Uri pending; // View/Share/WhatsApp waiting for its report
    private String day = "";
    private String until = ""; // last date of a lot summary // Aaslas numbers to update before the lot
    private String job; // lot as JSON: [{"no":"...","n":2}]

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true); // keeps collections and unsent records
        // Back gesture on newer Android versions
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::goBack);
        }
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                if ("app".equals(r.getUrl().getScheme())) {
                    if ("scan".equals(r.getUrl().getHost())) {
                        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                        i.setType("image/*");
                        startActivityForResult(i, 1);
                    } else if ("lot".equals(r.getUrl().getHost())) {
                        lotFile(r.getUrl());
                    } else {
                        job = r.getUrl().getQueryParameter("lot");
                        total = r.getUrl().getQueryParameter("total");
                        if (total == null) total = "";
                        fix = r.getUrl().getQueryParameter("fix");
                        pending = null;
                        day = "";
                        report = r.getUrl().getQueryParameter("report");
                        if (report != null && !report.matches("C\\d+")) report = null;
                        if (report != null) job = "[]";
                        until = "";
                        if (r.getUrl().getQueryParameter("summary") != null) {
                            report = ""; // no reference number: every lot between the dates
                            job = "[]";
                            until = portalDate(r.getUrl().getQueryParameter("to"));
                            day = portalDate(r.getUrl().getQueryParameter("from"));
                        }
                        String picked = r.getUrl().getQueryParameter("day");
                        if (picked != null) {
                            try {
                                day = new java.text.SimpleDateFormat("dd-MMM-yyyy", java.util.Locale.US)
                                    .format(new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse(picked));
                            } catch (java.text.ParseException e) { day = ""; }
                        }
                        openPortal();
                    }
                }
                return true;
            }
        });
        web.loadUrl("file:///android_asset/index.html");
        setContentView(web);
    }

    // Back button on older Android versions
    @Override
    public void onBackPressed() {
        goBack();
    }

    private void goBack() {
        if (web.canGoBack()) web.goBack();
        else finish();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == 2 && res == RESULT_OK && data != null && csv != null) {
            try (java.io.OutputStream out = getContentResolver().openOutputStream(data.getData())) {
                out.write(("\uFEFF" + csv).getBytes("UTF-8"));
                toast("Saved");
            } catch (java.io.IOException e) {
                toast("Could not save the file");
            }
        }
        if (req != 1 || res != RESULT_OK || data == null) return;
        try {
            TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                .process(InputImage.fromFilePath(this, data.getData()))
                .addOnSuccessListener(t -> showText(t.getText()))
                .addOnFailureListener(e -> toast("Could not read the image"));
        } catch (java.io.IOException e) {
            toast("Could not open the image");
        }
    }

   private void showText(String text) {
        String low = text.toLowerCase(java.util.Locale.ROOT);
        // Login and captcha images are deliberately not read out.
        if (low.contains("captcha") || low.contains("agent login") || text.trim().length() < 20) {
            toast("Login, captcha or very short images are not scanned");
            return;
        }
        new AlertDialog.Builder(this)
            .setTitle("Check the text")
            .setMessage(text)
            .setPositiveButton("Copy", (d, w) -> ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE))
                .setPrimaryClip(ClipData.newPlainText("scan", text)))
            .setNegativeButton("Close", null)
            .show();
    }

    // Searches the page and its frames.
    private static final String DOCS = "var D=[];(function w(d){D.push(d);[].forEach.call(d.querySelectorAll('frame,iframe'),function(f){try{if(f.contentDocument)w(f.contentDocument)}catch(e){}})})(document);";

    // After the user has logged in: Accounts, then the enquiry screen, once each.
    private void navigate(WebView v) {
        if (job != null || step > 1) return;
        final int now = step;
        String id = now == 0 ? "Accounts" : "Agent Enquire & Update Screen";
        v.evaluateJavascript("(function(){" + DOCS + "for(var i=0;i<D.length;i++){var a=D[i].getElementById('" + id + "');if(a){a.click();return true}}return false})()",
            r -> { if ("true".equals(r) && step == now) step = now + 1; });
    }

    private void startLot(WebView v) {
        try (java.io.InputStream in = getAssets().open("lot.js")) {
            String js = new java.util.Scanner(in, "UTF-8").useDelimiter("\\A").next().trim();
            String first = report != null ? "{\"phase\":\"report\",\"manual\":true,\"ref\":\"" + report + "\",\"day\":\"" + day + "\",\"until\":\"" + until + "\"}"
                : fix == null ? "{\"phase\":\"menu\"}"
                : "{\"phase\":\"fix\",\"k\":0,\"fix\":" + fix + "}";
            runLot(portal, v, js, job, first, 0);
        } catch (java.io.IOException e) {
            toast("Could not start the lot");
        }
    }

    // Looks at the page every 1.5 s and does the next step when it is ready.
    private void runLot(Dialog owner, WebView v, String js, String data, String state, int idle) {
        v.postDelayed(() -> {
            if (owner != portal || !owner.isShowing()) return;
            if (loggedAt == 0 || android.os.SystemClock.uptimeMillis() - loggedAt < 2000) {
                runLot(owner, v, js, data, state, 0); // not logged in yet, or just logged in
                return;
            }
            v.evaluateJavascript(js + "(" + data + "," + state + ")", r -> {
                if (owner != portal || !owner.isShowing()) return;
                try {
                    org.json.JSONObject now = new org.json.JSONObject(r);
                    String phase = now.getString("phase");
                    String doing = phase.equals("fix") ? "Updating Aaslaas number"
                        : phase.equals("pay") || phase.equals("ref") ? "Paying. Please do not cancel"
                        : phase.equals("report") || phase.equals("search") || phase.equals("format") || phase.equals("save") ? "Downloading report"
                        : "Creating lot";
                    status.setText(doing + "...\nDo not close this screen.");
                    org.json.JSONObject saved = now.optJSONObject("saved");
                    if (saved != null) {
                        web.evaluateJavascript("aslaasSaved(" + saved + ")", null);
                        now.remove("saved");
                    }
                    String ref = now.optString("copy");
                    if (!ref.isEmpty()) {
                        ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE))
                            .setPrimaryClip(ClipData.newPlainText("reference", ref));
                        toast("Payment done. Reference " + ref + " copied.");
                        web.evaluateJavascript("lotRef('" + ref + "'," + data + ")", null);
                        now.remove("copy");
                    }
                    org.json.JSONObject file = now.optJSONObject("file");
                    if (file != null) {
                        saveFile(file.getString("name"), file.getString("mime"), file.getString("data"), now.optString("ref"));
                        if (!now.optString("until").isEmpty()) {
                            web.evaluateJavascript("showSummary('" + file.getString("data") + "')", null);
                            portal.dismiss();
                            return;
                        }
                        now.remove("file");
                        String got = now.optString("ref");
                        if (got.matches("C\\d+")) web.evaluateJavascript("lotFound('" + got + "')", null);
                        if (pending != null) {
                            android.net.Uri next = pending;
                            pending = null;
                            portal.dismiss();
                            lotFile(next);
                            return;
                        }
                    }
                    if (phase.equals("aslaas")) {
                        owner.dismiss();
                        web.evaluateJavascript("showAslaas(" + now.getJSONArray("missing") + "," + data + ")", null);
                        return;
                    }
                    if (phase.equals("done")) {
                        blocker.setVisibility(android.view.View.GONE);
                        new AlertDialog.Builder(this).setTitle("Successful")
                            .setMessage(data.equals("[]") && now.optString("ref").isEmpty()
                                ? "Aaslaas updated on the portal. Close the portal to see the spreadsheet result."
                                : "Lot finished. Reference " + now.optString("ref"))
                            .setPositiveButton("OK", null).show();
                        return;
                    }
                    boolean moved = now.optInt("tick") != new org.json.JSONObject(state).optInt("tick");
                    int wait = moved ? 0 : idle + 1;
                    if (wait >= 20 || now.optBoolean("stop")) {
                        String note = now.optString("note", "Nothing happened for 30 seconds.");
                        now.remove("stop");
                        askRetry("Failed at step " + phase, note, () -> runLot(owner, v, js, data, now.toString(), 0));
                        return;
                    }
                    if (moved) now.remove("note");
                    runLot(owner, v, js, data, now.toString(), wait);
                } catch (org.json.JSONException e) {
                    if (idle + 1 >= 20) askRetry("Portal is not responding", "Nothing happened for 30 seconds.", () -> runLot(owner, v, js, data, state, 0));
                    else runLot(owner, v, js, data, state, idle + 1); // page still loading
                }
            });
        }, 1500);
    }

    private void askRetry(String title, String message, Runnable retry) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(message).setCancelable(false)
            .setPositiveButton("Retry", (d, w) -> retry.run())
            .setNegativeButton("Cancel", (d, w) -> { if (portal != null) portal.dismiss(); })
            .show();
    }

    private void saveFile(String name, String mime, String data, String ref) {
        try {
            byte[] bytes = android.util.Base64.decode(data, android.util.Base64.DEFAULT);
            name = name.replaceAll("[\\\\/:*?\"<>|]", "_");
            java.io.OutputStream out;
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                android.content.ContentValues values = new android.content.ContentValues();
                values.put("_display_name", name);
                values.put("mime_type", mime);
                android.net.Uri uri = getContentResolver()
                    .insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                getSharedPreferences("lots", 0).edit().putString(ref, uri + "|" + mime).apply();
                out = getContentResolver().openOutputStream(uri);
            } else {
                out = new java.io.FileOutputStream(new java.io.File(android.os.Environment
                    .getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), name));
            }
            try (java.io.OutputStream o = out) { o.write(bytes); }
            toast("Saved to Downloads: " + name);
        } catch (Exception e) {
            toast("Could not save the file: " + e.getMessage());
        }
    }

    // View Lot buttons: share the Excel, or make the one-page PDF to view or send.
    private void lotFile(android.net.Uri u) {
        String action = u.getQueryParameter("do");
        try {
            forgetUnreadable(u);
            if ("share".equals(action)) {
                String[] saved = getSharedPreferences("lots", 0).getString(u.getQueryParameter("ref"), "").split("\\|");
                if (saved.length < 2) { fetchReport(u); return; }
                send(android.net.Uri.parse(saved[0]), saved[1], false);
                return;
            }
            if ("add".equals(action)) { // typed reference: keep it once its report is on the phone
                String typed = new org.json.JSONObject(u.getQueryParameter("data")).optString("ref");
                if (!typed.matches("C\\d+")) return;
                if (getSharedPreferences("lots", 0).contains(typed)) web.evaluateJavascript("lotFound('" + typed + "')", null);
                else fetchReport(u);
                return;
            }
            if (android.os.Build.VERSION.SDK_INT < 29) { toast("PDF needs Android 10 or newer"); return; }
            org.json.JSONObject lot = new org.json.JSONObject(u.getQueryParameter("data"));
            String ref = lot.optString("ref");
            String[] saved = getSharedPreferences("lots", 0).getString(ref, "").split("\\|");
            if (saved.length < 2) { fetchReport(u); return; }
            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            try (java.io.InputStream in = getContentResolver().openInputStream(android.net.Uri.parse(saved[0]))) {
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) bytes.write(buf, 0, n);
            } catch (java.io.FileNotFoundException gone) {
                fetchReport(u);
                return;
            }
            String b64 = android.util.Base64.encodeToString(bytes.toByteArray(), android.util.Base64.NO_WRAP);
            web.evaluateJavascript("lotSheet('" + b64 + "','" + ref + "')", r -> {
                try {
                    android.net.Uri pdf = makePdf(new org.json.JSONObject(r), ref, lot.getString("date"));
                    if ("wa".equals(action)) send(pdf, "application/pdf", true);
                    else startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(pdf, "application/pdf")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
                } catch (Exception e) {
                    toast("Could not make the PDF from the Excel file");
                }
            });
        } catch (Exception e) {
            toast("Could not open: " + e.getMessage());
        }
    }

    // The Excel is not on the phone: get it from the portal, then carry on.
    private void fetchReport(android.net.Uri u) throws Exception {
        org.json.JSONObject lot = new org.json.JSONObject(u.getQueryParameter("data"));
        String ref = lot.optString("ref");
        if (!ref.matches("C\\d+")) { toast("This lot has no reference number"); return; }
        day = new java.text.SimpleDateFormat("dd-MMM-yyyy", java.util.Locale.US)
            .format(new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse(lot.getString("date")));
        pending = u;
        total = "";
        until = "";
        report = ref;
        fix = null;
        job = "[]";
        openPortal();
    }

    // An editor can replace the saved Excel, and Android then blocks this app from it.
    private void forgetUnreadable(android.net.Uri u) throws Exception {
        String ref = u.getQueryParameter("ref"), data = u.getQueryParameter("data");
        if (ref == null && data != null) ref = new org.json.JSONObject(data).optString("ref");
        String[] saved = getSharedPreferences("lots", 0).getString(ref, "").split("\\|");
        if (saved.length < 2) return;
        try (java.io.InputStream in = getContentResolver().openInputStream(android.net.Uri.parse(saved[0]))) {
            if (in == null) throw new java.io.FileNotFoundException();
        } catch (java.io.FileNotFoundException | SecurityException gone) {
            getSharedPreferences("lots", 0).edit().remove(ref).apply();
        }
    }

    private String portalDate(String iso) {
        try {
            return new java.text.SimpleDateFormat("dd-MMM-yyyy", java.util.Locale.US)
                .format(new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse(iso));
        } catch (Exception e) {
            return "";
        }
    }

    private void send(android.net.Uri file, String mime, boolean whatsapp) {
        Intent i = new Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, file)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (!whatsapp) { startActivity(Intent.createChooser(i, "Share")); return; }
        try {
            startActivity(i.setPackage("com.whatsapp"));
        } catch (android.content.ActivityNotFoundException e) {
            startActivity(i.setPackage("com.whatsapp.w4b"));
        }
    }

    private static final String LOGO = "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";

    // Splits cell text into lines that fit the column.
    private java.util.List<String> wrap(android.graphics.Paint p, String text, float width) {
        java.util.List<String> lines = new java.util.ArrayList<>();
        String line = "";
        for (String word : text.split(" ")) {
            String joined = line.isEmpty() ? word : line + " " + word;
            if (p.measureText(joined) <= width) { line = joined; continue; }
            if (!line.isEmpty()) lines.add(line);
            while (word.length() > 1 && p.measureText(word) > width) {
                int n = Math.max(1, p.breakText(word, true, width, null));
                lines.add(word.substring(0, n));
                word = word.substring(n);
            }
            line = word;
        }
        lines.add(line);
        return lines;
    }

    // Lays the Excel report out like the portal's printout: A4 portrait, fitted to one page.
    private android.net.Uri makePdf(org.json.JSONObject sheet, String ref, String date) throws Exception {
        org.json.JSONArray top = sheet.getJSONArray("top"), head = sheet.getJSONArray("head"), rows = sheet.getJSONArray("rows");
        int cols = head.length();
        float[] x = {27, 89, 159, 238, 318, 397, 446, 499, 552, 622, 683, 754, 816, 867, 949};
        if (cols != 14) {
            x = new float[cols + 1];
            for (int k = 0; k <= cols; k++) x[k] = 27 + k * 922f / cols;
        }
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(11);
        java.util.List<java.util.List<java.util.List<String>>> table = new java.util.ArrayList<>();
        float height = 425 + 80;
        for (int r = -1; r < rows.length(); r++) {
            java.util.List<java.util.List<String>> row = new java.util.ArrayList<>();
            int most = 1;
            for (int k = 0; k < cols; k++) {
                String t = r < 0 ? head.getString(k) : rows.getJSONArray(r).getString(k);
                row.add(wrap(p, t, x[k + 1] - x[k] - 3));
                most = Math.max(most, row.get(k).size());
            }
            table.add(row);
            if (r >= 0) height += Math.max(45, most * 13 + 12);
        }

        android.graphics.pdf.PdfDocument doc = new android.graphics.pdf.PdfDocument();
        android.graphics.pdf.PdfDocument.Page page = doc.startPage(
            new android.graphics.pdf.PdfDocument.PageInfo.Builder(595, 842, 1).create());
        android.graphics.Canvas c = page.getCanvas();
        float scale = Math.min(595f / 960, 842f / height);
        c.scale(scale, scale);
        byte[] logo = android.util.Base64.decode(LOGO, android.util.Base64.DEFAULT);
        c.drawBitmap(android.graphics.BitmapFactory.decodeByteArray(logo, 0, logo.length), null,
            new android.graphics.RectF(30, 14, 312, 118), new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));

        p.setColor(0xFF000000);
        float line = 166;
        for (int r = 0; r < top.length(); r++) {
            org.json.JSONArray cells = top.getJSONArray(r);
            String first = cells.getString(0);
            if (first.contains("REPORT") && cells.length() == 1) {
                p.setFakeBoldText(true);
                c.drawText(first, 220, 137, p);
            } else if (first.endsWith(":")) {
                p.setFakeBoldText(false);
                line += 21;
                p.setTextAlign(android.graphics.Paint.Align.RIGHT);
                c.drawText(first, 243, line, p);
                p.setTextAlign(android.graphics.Paint.Align.LEFT);
                if (cells.length() > 1) c.drawText(cells.getString(1), 249, line, p);
            } else {
                p.setFakeBoldText(true);
                line += 18;
                c.drawText(first, 13, line, p);
            }
        }

        float y = Math.max(360, line + 10);
        p.setColor(0xFFCCCCFF);
        c.drawRect(11, y, 949, y + 65, p);
        p.setColor(0xFFFFFFFF);
        for (int k = 1; k < cols; k++) c.drawRect(x[k] - 4, y, x[k] - 3, y + 65, p);
        p.setColor(0xFF000000);
        for (int r = 0; r < table.size(); r++) {
            java.util.List<java.util.List<String>> row = table.get(r);
            int most = 1;
            for (int k = 0; k < cols; k++) {
                p.setFakeBoldText(r == 0 && k == 0);
                java.util.List<String> parts = row.get(k);
                most = Math.max(most, parts.size());
                for (int n = 0; n < parts.size(); n++)
                    c.drawText(parts.get(n), x[k], y + (r == 0 ? 22 : 17) + 13 * n, p);
            }
            y += r == 0 ? 65 : Math.max(45, most * 13 + 12);
        }
        p.setColor(0xFFCCCCFF);
        c.drawRect(11, y, 685, y + 19, p);
        p.setColor(0xFF000000);
        p.setFakeBoldText(true);
        c.drawText("E-Banking Ref No", 24, y + 14, p);
        c.drawText("Total Deposit Amount", 314, y + 14, p);
        p.setFakeBoldText(false);
        c.drawText(ref, 24, y + 33, p);
        c.drawText(sheet.getString("total"), 314, y + 33, p);
        doc.finishPage(page);
        android.content.ContentValues values = new android.content.ContentValues();
        values.put("_display_name", ref + ".pdf");
        values.put("mime_type", "application/pdf");
        android.net.Uri uri = getContentResolver()
            .insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        try (java.io.OutputStream out = getContentResolver().openOutputStream(uri)) { doc.writeTo(out); }
        doc.close();
        return uri;
    }

    private void showError(String m) {
        new AlertDialog.Builder(this).setTitle("Portal did not load").setMessage(m).setPositiveButton("OK", null).show();
    }

    private void toast(String m) {
        Toast.makeText(this, m, Toast.LENGTH_LONG).show();
    }

    private LinearLayout blocker;
    private long loggedAt; // when the page after login appeared; 0 before that
    private android.widget.TextView status;

    // Asks first, then opens the portal.
    private void openPortal() {
        if (portal != null && portal.isShowing()) return;
        boolean paying = job != null && !"[]".equals(job);
        new AlertDialog.Builder(this)
            .setTitle("Open agent portal?")
            .setMessage(paying ? "This creates the lot and pays it automatically." : "You will need to type the captcha to log in.")
            .setPositiveButton("Open", (d, w) -> showPortal())
            .setNegativeButton("Cancel", (d, w) -> pending = null)
            .show();
    }

    // If no page has arrived in 30 s, offer to load it again.
    private void watchLoad(Dialog owner, WebView site) {
        site.postDelayed(() -> {
            if (owner != portal || !owner.isShowing() || site.getProgress() == 100) return;
            askRetry("Portal did not load", "Nothing happened for 30 seconds.", () -> { site.reload(); watchLoad(owner, site); });
        }, 30000);
    }

    private void showPortal() {
        if (portal != null && portal.isShowing()) return;
        portal = new Dialog(this, android.R.style.Theme_DeviceDefault_Light_Dialog_NoActionBar);
        portal.setCanceledOnTouchOutside(false);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        Button close = new Button(this);
        close.setText(job == null ? "Close portal" : "Cancel");
        final WebView site = new WebView(this);
        WebSettings s = site.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setUserAgentString(s.getUserAgentString().replace("; wv", "").replace("Version/4.0 ", ""));
        android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(site, true);
        toast("Loading portal...");
        site.setWebViewClient(new WebViewClient() {
            @Override
            public void onReceivedError(WebView v, WebResourceRequest r, android.webkit.WebResourceError e) {
                if (r.isForMainFrame()) showError("Page error: " + e.getDescription());
            }

            @Override
            public void onReceivedHttpError(WebView v, WebResourceRequest r, android.webkit.WebResourceResponse e) {
                if (r.isForMainFrame()) showError("Website replied with error " + e.getStatusCode());
            }

            // The connection is still cancelled; this only says why.
            @Override
            public void onReceivedSslError(WebView v, android.webkit.SslErrorHandler handler, android.net.http.SslError e) {
                handler.cancel();
                showError("Certificate error " + e.getPrimaryError() + " at " + android.net.Uri.parse(e.getUrl()).getHost());
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                if (!"dopagent.indiapost.gov.in".equals(android.net.Uri.parse(url).getHost())) return;
                // Only moves the view and cursor; the user types the captcha.
                final String find = "var a=[].slice.call(document.querySelectorAll('input')).filter(function(e){return e.type!='hidden'&&e.offsetParent});"
                    + "var i=a.findIndex(function(e){return e.type=='password'});"
                    + "var c=i<0?null:a.slice(i+1).find(function(e){return e.type=='text'});";
                v.evaluateJavascript("(function(){" + find + "return !!c})()", found -> {
                    if (!"true".equals(found)) {
                        if (loggedAt == 0) loggedAt = android.os.SystemClock.uptimeMillis();
                        if (job != null) blocker.setVisibility(android.view.View.VISIBLE);
                        navigate(v);
                        return;
                    }
                    blocker.setVisibility(android.view.View.GONE); // login page: you type the captcha
                    loggedAt = 0;
                    step = 0;
                    v.zoomBy(2.2f);
                    v.evaluateJavascript("(function(){var f={'AuthenticationFG.USER_PRINCIPAL':'DOP.MI2410010800003','AuthenticationFG.ACCESS_CODE':'Hardoi@123'};for(var k in f){var e=document.getElementById(k);if(e)e.value=f[k]}})()", null);
                    String full_text = text.getText();
                    String key = "Enter Captcha:";
                    String value = "";
                    int pos = full_text.indexOf(key);
                    if (pos != -1) {
                        int start = pos + key.length();

                        // Skip whitespace after Enter:
                        while (start < full_text.length() &&
                            Character.isWhitespace(full_text.charAt(start))) {
                            start++;
                        }

                        if (full_text.length() >= start + 6) {
                            value = full_text.substring(start, start + 6);
                        }    
                    }
                    String js_captcha =
                        "(function() {" +
                        "var c = document.getElementById('AuthenticationFG.VERIFICATION_CODE');" +
                        "if (c) {" +
                        "c.value = " + org.json.JSONObject.quote(value) + ";" +
                        "c.dispatchEvent(new Event('input', {bubbles:true}));" +
                        "c.dispatchEvent(new Event('change', {bubbles:true}));" +
                        "}" +
                        "})()";

                    v.evaluateJavascript(js_captcha, null);

                    v.evaluateJavascript(
                        "var btn = document.getElementById('VALIDATE_RM_PLUS_CREDENTIALS_CATCHA_DISABLED');" +
                        "if (btn) { btn.click(); }",
                        null
                    );

                    v.postDelayed(() -> {
                        v.requestFocus();
                        v.evaluateJavascript("(function(){" + find + "if(c){c.focus();c.scrollIntoView({block:'center',inline:'center'})}})()", null);
                    }, 500);
                });
            }
        });
        step = 0;
        android.widget.FrameLayout stack = new android.widget.FrameLayout(this);
        stack.addView(site);
        // Covers the portal while the app works, so touches cannot disturb it.
        blocker = new LinearLayout(this);
        blocker.setOrientation(LinearLayout.VERTICAL);
        blocker.setGravity(android.view.Gravity.BOTTOM);
        blocker.setClickable(true);
        blocker.setPadding(48, 48, 48, 48);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(android.view.Gravity.CENTER);
        card.setPadding(48, 64, 48, 64);
        android.graphics.drawable.GradientDrawable round = new android.graphics.drawable.GradientDrawable();
        round.setColor(0xFFFFFFFF);
        round.setCornerRadius(48);
        card.setBackground(round);
        card.setElevation(12);
        card.addView(new android.widget.ProgressBar(this));
        status = new android.widget.TextView(this);
        status.setTextSize(18);
        status.setTextColor(0xFF1A237E);
        status.setGravity(android.view.Gravity.CENTER);
        status.setPadding(0, 32, 0, 0);
        status.setText("Loading DOP portal...\nPlease wait.");
        card.addView(status);
        blocker.addView(card, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        blocker.setVisibility(job == null ? android.view.View.GONE : android.view.View.VISIBLE);
        stack.addView(blocker);
        loggedAt = 0;
        box.addView(stack, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        box.addView(close);
        portal.setCancelable(job == null); // while working, only the Cancel button closes it
        android.widget.TextView heading = new android.widget.TextView(this);
        heading.setText(job == null ? "Agent portal" : report != null ? "Download report" : fix != null ? "Update Aaslaas" : "Create lot");
        heading.setTextSize(22);
        heading.setTypeface(null, android.graphics.Typeface.BOLD);
        heading.setTextColor(0xFF1A237E);
        box.addView(heading, 0);
        if (job != null && !"[]".equals(job)) {
            try {
                android.widget.TextView count = new android.widget.TextView(this);
                count.setText(new org.json.JSONArray(job).length() + " account(s)" + (total.isEmpty() ? "" : " \u00b7 \u20b9" + total));
                count.setTextSize(16);
                box.addView(count, 1);
            } catch (org.json.JSONException ignored) { }
        }
        box.setPadding(36, 36, 36, 36);
        close.setTextColor(0xFFFFFFFF);
        close.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF1565C0));
        close.setText(job == null ? "Close portal" : job.equals("[]") ? "Cancel" : "Cancel making lot");
        portal.setContentView(box);
        close.setOnClickListener(v -> portal.dismiss());
        portal.setOnDismissListener(d -> site.destroy());
        site.setWebChromeClient(new android.webkit.WebChromeClient()); // shows the portal's OK/Cancel boxes
        // Saves the report to the phone's Downloads folder, using the portal login.
        site.setDownloadListener((url, agent, disposition, mime, length) -> {
            try {
                String name = android.webkit.URLUtil.guessFileName(url, disposition, mime);
                android.app.DownloadManager.Request req = new android.app.DownloadManager.Request(android.net.Uri.parse(url));
                String cookie = android.webkit.CookieManager.getInstance().getCookie(url);
                if (cookie != null) req.addRequestHeader("Cookie", cookie);
                req.addRequestHeader("User-Agent", agent);
                req.setMimeType(mime);
                req.setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                req.setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_DOWNLOADS, name);
                ((android.app.DownloadManager) getSystemService(DOWNLOAD_SERVICE)).enqueue(req);
                toast("Downloading " + name);
            } catch (Exception e) {
                toast("Download failed: " + e.getMessage());
            }
        });
        portal.show();
        android.util.DisplayMetrics screen = getResources().getDisplayMetrics();
        portal.getWindow().setLayout((int) (screen.widthPixels * 0.94f), (int) (screen.heightPixels * 0.85f));
        site.loadUrl(PORTAL);
        watchLoad(portal, site);
        if (job != null) startLot(site);
    }
}
