// SPDX-License-Identifier: Apache-2.0
// Copyright The PortalPilot Authors

package io.github.randallyanh.portalpilot.core;

import java.io.UnsupportedEncodingException;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Decides what to do with a Wi-Fi login page.
 *
 * Only "click-through" pages are handled: pages where a person would tick the terms box
 * and press Accept / Connect / Continue. Anything that asks for a password, personal
 * details, a code or a payment is never submitted; the person is asked instead.
 * Marketing opt-in boxes are never ticked.
 */
public final class Planner {

    private Planner() {}

    /** Why a page is left to the person. Earlier entries win when several apply. */
    public enum Blocker {
        PAYMENT, PASSWORD, ACCESS_CODE, PERSONAL_INFO,
        /** A box or choice that must be set but is not plainly "I accept the terms". */
        CONSENT,
        NO_ACTION;

        /** Reported even when the form does not look like a login form. */
        boolean strong() { return this == PAYMENT || this == PASSWORD || this == ACCESS_CODE; }
    }

    /** One HTTP request that would press the page's accept control. */
    public static final class Plan {
        public final String method;     // GET or POST
        public final URL url;
        public final String body;       // form-encoded, POST only
        public final String control;    // what was "pressed", for logs
        Plan(String method, URL url, String body, String control) {
            this.method = method; this.url = url; this.body = body; this.control = control;
        }
        @Override public String toString() { return method + " " + url + (body != null ? " [" + body + "]" : "") + " via '" + control + "'"; }
    }

    public static final class Verdict {
        public final Plan plan;
        public final Blocker blocker;
        Verdict(Plan plan, Blocker blocker) { this.plan = plan; this.blocker = blocker; }
        public boolean ok() { return plan != null; }
    }

    // Words on buttons and links that mean "let me online". Several languages.
    static final Pattern ACCEPT = Pattern.compile(
            "\\b(accept|agree|i agree|i accept|continue|connect|get online|go online|start browsing|"
                    + "access (the )?internet|get connected|proceed|submit|ok|okay|yes|enter|start|go|log ?in|sign ?in|"
                    + "free (wi-?fi|internet|access)|accepter|j'accepte|continuer|se connecter|aceptar|acepto|"
                    + "conectar|continuar|akzeptieren|zustimmen|verbinden|weiter|accetto|accetta|connetti|aceitar|"
                    + "concordo|accepteren|akkoord|verbinden|принять|согласен|подключиться|kabul|bağlan)\\b"
                    + "|同意|接受|连接|連接|继续|繼續|上网|上網|登录|登入|确定|確定|接続|同意する|동의|연결|확인",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    // Strong words weigh more than generic ones like "submit" or "ok".
    static final Pattern STRONG = Pattern.compile(
            "\\b(accept|agree|connect|get online|go online|start browsing|access (the )?internet|get connected)\\b"
                    + "|同意|接受|连接|連接|上网|上網|接続|동의|연결",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    static final Pattern NEGATIVE = Pattern.compile(
            "\\b(decline|disagree|reject|cancel|back|logout|log out|sign out|register|sign up|signup|"
                    + "create account|forgot|reset|search|subscribe|buy|purchase|pay|upgrade|premium|"
                    + "facebook|google|apple|twitter|instagram|linkedin)\\b"
                    + "|不同意|拒绝|取消|注册|註冊|返回|购买|購買|支付|付款",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    static final Pattern TERMS = Pattern.compile(
            "\\b(terms|conditions|agree|accept|policy|policies|rules|acceptable use|aup|eula|t&c|t ?& ?cs?)\\b"
                    + "|同意|条款|條款|协议|協議|规则|規則|利用規約|約款",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    static final Pattern MARKETING = Pattern.compile(
            "\\b(newsletter|marketing|offers?|promotions?|promotional|subscribe|news|updates|partners|"
                    + "third.part(y|ies)|remember me|keep me)\\b|订阅|訂閱|营销|優惠|优惠|推广",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    static final Pattern PERSONAL = Pattern.compile(
            "e-?mail|phone|mobile|msisdn|tel\\b|cell|name|surname|first.?name|last.?name|birth|dob|age\\b|gender|"
                    + "postcode|zip|address|country|user(name)?\\b|login\\b|account|member|card.?number|"
                    + "邮箱|郵箱|手机|手機|电话|電話|姓名|名字|会员|會員",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    static final Pattern CODE = Pattern.compile(
            "voucher|code|pin\\b|room|ticket|token|otp|passcode|access.?key|验证码|驗證碼|房间|房號|密码|密碼",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    static final Pattern PAY = Pattern.compile(
            "credit|card|cvv|cvc|expiry|expiration|payment|billing|paypal|信用卡|支付",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    static final Pattern NAVIGATE = Pattern.compile(
            "location(?:\\.href)?\\s*=\\s*['\"]([^'\"]{1,2000})['\"]|location\\.(?:replace|assign)\\(\\s*['\"]([^'\"]{1,2000})['\"]");
    /** Input types that are not typed into. Anything else (text, tel, "phone", made-up types) is a text box. */
    private static final Set<String> NOT_TYPED = new HashSet<>(java.util.Arrays.asList(
            "checkbox", "radio", "hidden", "submit", "image", "reset", "button", "range", "color"));
    static final Pattern OPTIONAL = Pattern.compile("optional|可选|選填|选填", Pattern.CASE_INSENSITIVE);

    private static List<Html.Field> allFields(Html.Page page) {
        List<Html.Field> all = new ArrayList<>(page.looseFields);
        for (Html.Form f : page.forms) all.addAll(f.fields);
        return all;
    }

    public static Verdict plan(Html.Page page) {
        Plan best = null;
        int bestScore = 0;
        Blocker blocked = null;

        for (Html.Form form : page.forms) {
            Blocker b = blocker(form);
            Html.Field button = pickButton(form, page.looseFields);
            int score = score(form, button);
            if (b != null && (score > 0 || b.strong())) {
                if (blocked == null || b.ordinal() < blocked.ordinal()) blocked = b;
                continue;
            }
            if (score <= 0) continue;
            if (score > bestScore) {
                Plan p = build(page, form, button);
                if (p != null) { best = p; bestScore = score; }
            }
        }

        if (best == null) {
            List<Html.Link> links = new ArrayList<>(page.links);
            for (Html.Field f : allFields(page)) {
                if (!f.type.equals("button") && !f.tag.equals("button")) continue;
                Matcher m = NAVIGATE.matcher(f.onclick);
                if (!m.find()) continue;
                Html.Link l = new Html.Link(m.group(1) != null ? m.group(1) : m.group(2));
                l.text = f.label.isEmpty() ? String.valueOf(f.value) : f.label;
                links.add(l);
            }
            for (Html.Link l : links) {
                String t = l.text.trim();
                if (t.isEmpty() || t.length() > 60 || !ACCEPT.matcher(t).find() || NEGATIVE.matcher(t).find()) continue;
                if (!STRONG.matcher(t).find() && !t.toLowerCase(Locale.ROOT).matches(".*\\b(continue|start|go|proceed|ok)\\b.*")) continue;
                String href = l.href.trim();
                if (href.isEmpty() || href.startsWith("#") || href.toLowerCase(Locale.ROOT).startsWith("javascript:")
                        || href.toLowerCase(Locale.ROOT).startsWith("mailto:") || href.toLowerCase(Locale.ROOT).endsWith(".pdf")) continue;
                URL u = page.resolve(href);
                if (u == null) continue;
                int s = STRONG.matcher(t).find() ? 3 : 1;
                if (s > bestScore) { best = new Plan("GET", u, null, t); bestScore = s; }
            }
        }

        if (best != null) return new Verdict(best, null);
        return new Verdict(null, blocked != null ? blocked : Blocker.NO_ACTION);
    }

    /** Why a person has to handle this form, or null when it is a plain click-through. */
    static Blocker blocker(Html.Form form) {
        Blocker worst = null;
        Set<String> radioGroups = new HashSet<>();
        Set<String> radioChosen = new HashSet<>();
        Set<String> radioRequired = new HashSet<>();
        for (Html.Field f : form.fields) {
            if (f.disabled || f.hidden || f.isSubmit()) continue;
            String d = f.describe();
            Blocker b = null;
            if (f.type.equals("password")) {
                b = Blocker.PASSWORD;
            } else if (f.type.equals("email") || f.type.equals("tel") || f.type.equals("phone")
                    || f.type.equals("file")) {
                b = Blocker.PERSONAL_INFO;
            } else if (f.type.equals("checkbox")) {
                if (f.required && (MARKETING.matcher(d).find() || !TERMS.matcher(d).find())) b = Blocker.CONSENT;
            } else if (f.type.equals("radio")) {
                radioGroups.add(f.name);
                if (f.checked) radioChosen.add(f.name);
                if (f.required) radioRequired.add(f.name);
            } else if (f.tag.equals("select")) {
                boolean chosen = false;
                for (String[] o : f.options) if (!o[1].isEmpty()) chosen = true;
                boolean placeholder = !f.options.isEmpty() && f.options.get(0)[0] != null && f.options.get(0)[0].isEmpty();
                if (f.required && (PERSONAL.matcher(d).find() || (!chosen && placeholder))) b = Blocker.PERSONAL_INFO;
            } else if (f.tag.equals("textarea") || (f.tag.equals("input") && !NOT_TYPED.contains(f.type))) {
                if (OPTIONAL.matcher(d).find() && !f.required) {
                    b = null;                                       // left empty, as a person would
                } else if (PAY.matcher(d).find()) {
                    b = Blocker.PAYMENT;
                } else if (CODE.matcher(d).find()) {
                    b = Blocker.ACCESS_CODE;
                } else if (PERSONAL.matcher(d).find() || f.required) {
                    b = Blocker.PERSONAL_INFO;                      // personal, or required and unknown
                }
            }
            if (b != null && (worst == null || b.ordinal() < worst.ordinal())) worst = b;
        }
        for (String g : radioRequired) {
            if (!radioChosen.contains(g) && (worst == null || Blocker.CONSENT.ordinal() < worst.ordinal())) {
                worst = Blocker.CONSENT;
            }
        }
        return worst;
    }

    static Html.Field pickButton(Html.Form form) { return pickButton(form, new ArrayList<>()); }

    /**
     * The button a person would press. A disabled one counts only when ticking a checkbox is
     * what unlocks it: one in the form, or one outside every form (never submitted) that is a
     * terms box or whose script names the button. A button whose script sets a field from an
     * argument we cannot read is skipped: we would not know what it sends, and the page's own
     * default may well mean "decline".
     */
    static Html.Field pickButton(Html.Form form, List<Html.Field> loose) {
        Html.Field best = null;
        int bestScore = -1;
        boolean hasCheckbox = false;
        for (Html.Field f : form.fields) if (f.type.equals("checkbox")) hasCheckbox = true;
        for (Html.Field f : form.fields) {
            if (!f.isSubmit() || (f.disabled && !hasCheckbox && !unlockedBy(loose, f))) continue;
            if (unclearChange(form, f)) continue;
            String t = (f.label + " " + (f.value == null ? "" : f.value) + " " + f.hint).trim();
            if (NEGATIVE.matcher(t).find()) continue;
            int s = STRONG.matcher(t).find() ? 3 : ACCEPT.matcher(t).find() ? 2 : t.isEmpty() ? 1 : 0;
            if (s > bestScore) { best = f; bestScore = s; }
        }
        return best;
    }

    static int score(Html.Form form, Html.Field button) {
        int s = 0;
        if (button != null) {
            String t = (button.label + " " + (button.value == null ? "" : button.value) + " " + button.hint);
            if (STRONG.matcher(t).find()) s += 4;
            else if (ACCEPT.matcher(t).find()) s += 2;
            else if (t.trim().isEmpty()) s += 1;
        }
        for (Html.Field f : form.fields) {
            if (f.type.equals("checkbox") && TERMS.matcher(f.describe()).find()) s += 2;
        }
        if (TERMS.matcher(form.text).find()) s += 1;
        if (button == null && s < 3) return 0; // nothing to press and no strong signal
        if (button != null && s < 2) return 0; // e.g. a search box
        String action = form.action.toLowerCase(Locale.ROOT);
        if (action.contains("search")) return 0;
        return s;
    }

    // e.g. onclick="document.forms[0].answer.value='1'" or getElementById('agree').value = "yes"
    private static final Pattern SET_VALUE = Pattern.compile(
            "(?:\\.([\\w-]{1,100})|getElementById\\(\\s*['\"]([\\w-]{1,100})['\"]\\s*\\)|\\[['\"]([\\w-]{1,100})['\"]\\])\\.value\\s*=\\s*"
                    + "(?:'([^']{0,500})'|\"([^\"]{0,500})\"|(-?\\d{1,20}(?:\\.\\d{1,20})?))");

    /** A checkbox outside every form that unlocks this disabled button. */
    static boolean unlockedBy(List<Html.Field> loose, Html.Field button) {
        for (Html.Field f : loose) {
            if (!f.type.equals("checkbox")) continue;
            String d = f.describe().replace('_', ' ');
            if (MARKETING.matcher(d).find()) continue;
            if (TERMS.matcher(d).find()) return true;
            if (!button.id.isEmpty() && f.onclick.contains(button.id) && f.onclick.contains("disabled")) return true;
        }
        return false;
    }

    // A field's value set from a function argument we could not read.
    private static final Pattern UNKNOWN_VALUE = Pattern.compile(
            "(?:\\.([\\w-]{1,100})|getElementById\\(\\s*['\"]([\\w-]{1,100})['\"]\\s*\\)|\\[['\"]([\\w-]{1,100})['\"]\\])\\.value\\s*=\\s*"
                    + Pattern.quote(Html.UNKNOWN));

    /** True when the button's script sets one of the form's fields from an argument we cannot read. */
    static boolean unclearChange(Html.Form form, Html.Field button) {
        Matcher m = UNKNOWN_VALUE.matcher(button.onclick);
        while (m.find()) {
            String target = m.group(1) != null ? m.group(1) : m.group(2) != null ? m.group(2) : m.group(3);
            for (Html.Field f : form.fields) {
                if (f != button && (target.equals(f.name) || target.equals(f.id))) return true;
            }
        }
        return false;
    }

    /** Field changes a button's onclick would make, read without running any script. */
    static java.util.Map<Html.Field, String> onclickValues(Html.Form form, Html.Field button) {
        java.util.Map<Html.Field, String> values = new java.util.HashMap<>();
        if (button == null || button.onclick.isEmpty()) return values;
        Matcher m = SET_VALUE.matcher(button.onclick);
        while (m.find()) {
            String target = m.group(1) != null ? m.group(1) : m.group(2) != null ? m.group(2) : m.group(3);
            String v = m.group(4) != null ? m.group(4) : m.group(5) != null ? m.group(5) : m.group(6);
            for (Html.Field f : form.fields) {
                if (f != button && (target.equals(f.name) || target.equals(f.id))) values.put(f, v);
            }
        }
        return values;
    }

    static Plan build(Html.Page page, Html.Form form, Html.Field button) {
        java.util.Map<Html.Field, String> set = onclickValues(form, button);
        URL url = page.resolve(form.action.isEmpty() ? page.url.toString() : form.action);
        if (url == null) return null;
        String proto = url.getProtocol();
        if (!proto.equals("http") && !proto.equals("https")) return null;

        StringBuilder body = new StringBuilder();
        Set<String> radios = new HashSet<>();

        for (Html.Field f : form.fields) {
            String value = set.containsKey(f) ? set.get(f) : f.value;
            if ((f.disabled && f != button) || f.name.isEmpty()) continue;
            if (f.isSubmit() || f.type.equals("reset") || f.type.equals("button")) {
                if (f != button) continue;
                if (f.type.equals("image")) {
                    append(body, f.name + ".x", "1");
                    append(body, f.name + ".y", "1");
                } else {
                    append(body, f.name, value == null ? "" : value);
                }
                continue;
            }
            switch (f.type) {
                case "checkbox": {
                    // Tick only boxes that plainly say "I accept the terms"; never marketing,
                    // even when the page pre-ticked it. Other boxes stay as the page set them.
                    String d = f.describe();
                    boolean tick = f.checked;
                    if (MARKETING.matcher(d).find()) tick = false;
                    else if (TERMS.matcher(d).find()) tick = true;
                    if (tick) append(body, f.name, value == null ? "on" : value);
                    break;
                }
                case "radio":
                    // Only what the page pre-selected, like a browser. Never guess a choice.
                    if (f.checked && radios.add(f.name)) append(body, f.name, value == null ? "on" : value);
                    break;
                default:
                    if (f.tag.equals("select")) {
                        String v = null;
                        for (String[] o : f.options) if (!o[1].isEmpty()) { v = o[0]; break; }
                        if (v == null && !f.options.isEmpty()) v = f.options.get(0)[0];
                        if (v != null) append(body, f.name, v);
                    } else {
                        append(body, f.name, value == null ? "" : value);
                    }
            }
        }

        String control = button == null ? "(form)" : (button.label.isEmpty() ? String.valueOf(button.value) : button.label);
        if (form.method.equals("post")) return new Plan("POST", url, body.toString(), control);
        String q = body.toString();
        URL get = page.resolve(url.toString().replaceAll("[?#].*$", "") + (q.isEmpty() ? "" : "?" + q));
        return get == null ? null : new Plan("GET", get, null, control);
    }

    private static void append(StringBuilder sb, String k, String v) {
        if (sb.length() > 0) sb.append('&');
        sb.append(enc(k)).append('=').append(enc(v));
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new AssertionError(e);
        }
    }
}
