package com.safematrix.cloner.runtime;

import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.util.Base64;

import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.List;

/** Routes the native OpenAuthTask result back to the Idlefish instance that started it. */
final class IdlefishAlipayAuthRoute {
    private static final String IDLEFISH_PACKAGE = "com.taobao.idlefish";
    private static final String ALIPAY_PACKAGE = "com.eg.android.AlipayGphone";
    private static final String OPEN_AUTH_APP_ID = "20001129";
    private static final String ACCOUNT_AUTH_APP_ID = "20000067";
    private static final int MAX_QUERY_LENGTH = 64 * 1024;

    private IdlefishAlipayAuthRoute() {}

    static void rewrite(Intent intent, String clonePackage) {
        if (!Intent.ACTION_VIEW.equals(intent.getAction()) || intent.getSelector() != null
                || !clonePackage.startsWith(IDLEFISH_PACKAGE + ".ljm")) return;
        ComponentName component = intent.getComponent();
        String targetPackage = intent.getPackage();
        if (targetPackage != null && !ALIPAY_PACKAGE.equals(targetPackage)) return;
        if (component != null && !ALIPAY_PACKAGE.equals(component.getPackageName())) return;
        if (targetPackage == null && component == null) return;
        Uri request = intent.getData();
        if (!isStartAppLink(request)) return;

        String query = request.getEncodedQuery();
        if (query == null || query.length() > MAX_QUERY_LENGTH) return;
        int payloadStart = -1;
        int payloadEnd = -1;
        String appId = null;
        // Replace only the envelope value. Keep all other URI bytes as the SDK supplied them.
        for (int start = 0; start < query.length(); ) {
            int end = query.indexOf('&', start);
            if (end < 0) end = query.length();
            int equals = query.indexOf('=', start);
            String key = Uri.decode(query.substring(start, equals >= 0 && equals < end ? equals : end));
            if ("payload".equals(key) || "appId".equals(key)) {
                if (equals < 0 || equals >= end) return;
                if ("payload".equals(key)) {
                    if (payloadStart >= 0) return;
                    payloadStart = equals + 1;
                    payloadEnd = end;
                } else {
                    if (appId != null) return;
                    appId = Uri.decode(query.substring(equals + 1, end));
                }
            }
            start = end + 1;
        }
        if (payloadStart < 0 || !OPEN_AUTH_APP_ID.equals(appId)) return;

        try {
            byte[] decoded = Base64.decode(Uri.decode(query.substring(payloadStart, payloadEnd)), Base64.NO_WRAP);
            JSONObject payload = new JSONObject(new String(decoded, StandardCharsets.UTF_8));
            Object session = payload.opt("session");
            Object businessUrl = payload.opt("mqpURL");
            if (!IDLEFISH_PACKAGE.equals(payload.opt("package"))
                    || !ACCOUNT_AUTH_APP_ID.equals(payload.opt("appId"))
                    || !(session instanceof String) || ((String) session).isEmpty()
                    || !(businessUrl instanceof String)) return;
            Uri inner = Uri.parse((String) businessUrl);
            if (!isStartAppLink(inner) || !hasSingleParameter(inner, "appId", ACCOUNT_AUTH_APP_ID)
                    || !hasSingleParameter(inner, "mqpPkgName", IDLEFISH_PACKAGE)) return;

            // Alipay reads the outer package for the Android callback component. mqpURL (including
            // its source package, scheme and authorization URL) and the session are business data.
            payload.put("package", clonePackage);
            String encoded = Base64.encodeToString(payload.toString().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
            String rewritten = query.substring(0, payloadStart) + Uri.encode(encoded) + query.substring(payloadEnd);
            intent.setDataAndType(request.buildUpon().encodedQuery(rewritten).build(), intent.getType());
        } catch (IllegalArgumentException | JSONException ignored) {
            // Leave unrecognized SDK payloads untouched. Never log the request or result.
        }
    }

    private static boolean isStartAppLink(Uri uri) {
        return uri != null && "alipays".equals(uri.getScheme())
                && "platformapi".equals(uri.getEncodedAuthority()) && "/startapp".equals(uri.getEncodedPath());
    }

    private static boolean hasSingleParameter(Uri uri, String key, String expected) {
        List<String> values = uri.getQueryParameters(key);
        return values.size() == 1 && expected.equals(values.get(0));
    }
}
