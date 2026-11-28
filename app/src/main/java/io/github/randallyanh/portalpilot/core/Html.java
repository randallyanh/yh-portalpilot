// SPDX-License-Identifier: Apache-2.0
// Copyright The PortalPilot Authors

package io.github.randallyanh.portalpilot.core;

import java.net.MalformedURLException;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A small, forgiving HTML reader that extracts only what a Wi-Fi login page needs:
 * forms and their fields, links, the title, and redirects (meta refresh and simple
 * JavaScript location changes). It never executes anything.
 */
public final class Html {

    private Html() {}

    /** One form control: input, button, select or textarea. */
    public static final class Field {
        public final String tag;          // input, button, select, textarea
        public final String type;         // lower case; "text" if missing
        public final String name;
        public String value;
        public final String id;
        public final boolean checked;
        public boolean required;
        public final boolean disabled;
        public final boolean hidden;      // type=hidden, hidden attribute or display:none
        public final String hint;         // placeholder, aria-label, title, autocomplete
        public String label = "";         // <label> text or button text
        public final List<String[]> options = new ArrayList<>(); // select: {value, selected?"1":""}
        public String onclick;            // script on a button, read (never run) for field changes
        final String formAttr;

        Field(String tag, Map<String, String> a) {
            this.tag = tag;
            String t = a.getOrDefault("type", tag.equals("button") ? "submit" : "text");
            this.type = t.trim().toLowerCase(Locale.ROOT);
            this.name = a.getOrDefault("name", "");
            this.value = a.get("value");
            this.id = a.getOrDefault("id", "");
            this.checked = a.containsKey("checked");
            this.required = a.containsKey("required") || "true".equals(a.get("aria-required"));
            this.disabled = a.containsKey("disabled");
            String style = a.getOrDefault("style", "").replace(" ", "").toLowerCase(Locale.ROOT);
            this.hidden = type.equals("hidden") || a.containsKey("hidden")
                    || style.contains("display:none") || style.contains("visibility:hidden");
            this.hint = (a.getOrDefault("placeholder", "") + " " + a.getOrDefault("aria-label", "")
                    + " " + a.getOrDefault("title", "") + " " + a.getOrDefault("autocomplete", "")).trim();
            this.formAttr = a.getOrDefault("form", "");
            this.onclick = a.getOrDefault("onclick", "");
        }

        public boolean isSubmit() {
            if ((tag.equals("button") && type.equals("submit"))
                    || (tag.equals("input") && (type.equals("submit") || type.equals("image")))) return true;
            // <input type="button" onclick="...form.submit()"> behaves like a submit button
            return type.equals("button") && onclick.contains("submit(");
        }

        /** Everything a person would read about this control, for keyword checks. */
        public String describe() {
            return (name + " " + id + " " + hint + " " + label + " "
                    + (isSubmit() && value != null ? value : "")).toLowerCase(Locale.ROOT);
        }

        @Override public String toString() { return tag + "[" + type + "] " + name + " '" + label + "'"; }
    }

    public static final class Form {
        public final String action;   // raw attribute, may be empty
        public final String method;   // "get" or "post"
        public final String id;
        public final List<Field> fields = new ArrayList<>();
        public String text = "";      // visible text inside the form

        Form(Map<String, String> a) {
            this.action = a.getOrDefault("action", "");
            this.method = a.getOrDefault("method", "get").trim().toLowerCase(Locale.ROOT);
            this.id = a.getOrDefault("id", "");
        }
    }

    public static final class Link {
        public final String href;
        public String text = "";
        Link(String href) { this.href = href; }
    }

    public static final class Page {
        public final URL url;
        public String title = "";
        public final List<Form> forms = new ArrayList<>();
        public final List<Field> looseFields = new ArrayList<>();
        public final List<Link> links = new ArrayList<>();
        public String text = "";          // visible text of the whole page
        public String refresh;            // meta refresh / JS redirect target (raw)
        public String scripts = "";       // inline script text (read, never run)

        Page(URL url) { this.url = url; }

        public URL resolve(String ref) {
            return Html.resolve(url, ref);
        }
    }

    /**
     * Resolves a link the way browsers do. java.net.URL is used on purpose: login pages often
     * contain addresses that the stricter java.net.URI rejects (spaces, '|', raw unicode).
     */
    @SuppressWarnings("deprecation")
    public static URL resolve(URL base, String ref) {
        try {
            return new URL(base, ref == null ? "" : ref.trim());
        } catch (MalformedURLException e) {
            return null;
        }
    }

    private static final Pattern META_URL = Pattern.compile("url\\s*=\\s*['\"]?([^'\";]{1,2000})", Pattern.CASE_INSENSITIVE);
    private static final Pattern JS_REDIRECT = Pattern.compile(
            "(?:(?:window|document|top|self|parent)\\.)?location(?:\\.href)?\\s*=\\s*[\"']([^\"']{1,2000})[\"']"
                    + "|location\\.(?:replace|assign)\\(\\s*[\"']([^\"']{1,2000})[\"']");
    /** Longest label or link text kept; enough for any real button or checkbox sentence. */
    private static final int MAX_LABEL = 300;

    /** One piece of the page: text, a start tag or an end tag. */
    private static final class Token {
        static final int TEXT = 0, START = 1, END = 2;
        int kind;
        String tag = "";
        String text = "";
        Map<String, String> attrs = Collections.emptyMap();
    }

    /**
     * Splits HTML into tokens in a single pass (no regular expressions, no backtracking), so a
     * hostile page cannot make parsing slow. Comments and doctype are skipped; the contents of
     * script, style and template are returned as one text token (scripts are kept for reading).
     */
    private static final class Scanner {
        private final String s;
        private final int n;
        private int i;
        private String rawUntil;     // inside script/style/template/textarea: read up to its end tag
        private final StringBuilder scripts;

        Scanner(String s, StringBuilder scripts) {
            this.s = s;
            this.n = s.length();
            this.scripts = scripts;
        }

        Token next() {
            while (i < n) {
                if (rawUntil != null) {
                    String tag = rawUntil;
                    rawUntil = null;
                    int end = findEndTag(tag, i);
                    String raw = s.substring(i, end < 0 ? n : end);
                    i = end < 0 ? n : end;
                    if (tag.equals("script")) scripts.append(raw).append('\n');
                    if (tag.equals("textarea")) return text(raw);
                    continue;
                }
                int lt = s.indexOf('<', i);
                if (lt < 0) {
                    Token t = text(s.substring(i));
                    i = n;
                    return t;
                }
                if (lt > i) {
                    Token t = text(s.substring(i, lt));
                    i = lt;
                    return t;
                }
                // s[i] == '<'
                if (s.startsWith("<!--", i)) {
                    int end = s.indexOf("-->", i + 4);
                    i = end < 0 ? n : end + 3;
                    continue;
                }
                char c = i + 1 < n ? s.charAt(i + 1) : ' ';
                if (c == '!' || c == '?') {
                    int end = s.indexOf('>', i);
                    i = end < 0 ? n : end + 1;
                    continue;
                }
                boolean closing = c == '/';
                int nameStart = i + (closing ? 2 : 1);
                if (nameStart >= n || !isLetter(s.charAt(nameStart))) {
                    i++;
                    return text("<");
                }
                int j = nameStart;
                while (j < n && isNameChar(s.charAt(j))) j++;
                Token t = new Token();
                t.kind = closing ? Token.END : Token.START;
                t.tag = s.substring(nameStart, j).toLowerCase(Locale.ROOT);
                Map<String, String> attrs = closing ? null : new LinkedHashMap<>();
                j = readAttributes(j, attrs);
                if (j < 0) {          // unterminated tag: the rest of the page is not usable
                    i = n;
                    return null;
                }
                i = j;
                if (attrs != null) t.attrs = attrs;
                if (!closing && (t.tag.equals("script") || t.tag.equals("style")
                        || t.tag.equals("template") || t.tag.equals("textarea"))) rawUntil = t.tag;
                return t;
            }
            return null;
        }

        /** Reads attributes up to and including '>'. Returns the index after '>', or -1. */
        private int readAttributes(int j, Map<String, String> attrs) {
            while (j < n) {
                char c = s.charAt(j);
                if (c == '>') return j + 1;
                if (Character.isWhitespace(c) || c == '/') {
                    j++;
                    continue;
                }
                int ks = j;
                while (j < n) {
                    char k = s.charAt(j);
                    if (Character.isWhitespace(k) || k == '/' || k == '>' || k == '=') break;
                    j++;
                }
                if (j == ks) j++;    // a stray quote or '=': skip it
                String key = s.substring(ks, j).toLowerCase(Locale.ROOT);
                int k = j;
                while (k < n && Character.isWhitespace(s.charAt(k))) k++;
                String value = "";
                if (k < n && s.charAt(k) == '=') {
                    k++;
                    while (k < n && Character.isWhitespace(s.charAt(k))) k++;
                    if (k < n && (s.charAt(k) == '"' || s.charAt(k) == '\'')) {
                        int close = s.indexOf(s.charAt(k), k + 1);
                        if (close < 0) return -1;
                        value = s.substring(k + 1, close);
                        j = close + 1;
                    } else {
                        int vs = k;
                        while (k < n && !Character.isWhitespace(s.charAt(k)) && s.charAt(k) != '>') k++;
                        value = s.substring(vs, k);
                        j = k;
                    }
                }
                if (attrs != null && !key.isEmpty() && !attrs.containsKey(key)) attrs.put(key, decode(value));
            }
            return -1;
        }

        private int findEndTag(String tag, int from) {
            int k = from;
            while (true) {
                k = s.indexOf("</", k);
                if (k < 0) return -1;
                if (s.regionMatches(true, k + 2, tag, 0, tag.length())) return k;
                k += 2;
            }
        }

        private static Token text(String raw) {
            Token t = new Token();
            t.kind = Token.TEXT;
            t.text = raw;
            return t;
        }

        private static boolean isLetter(char c) {
            return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
        }

        private static boolean isNameChar(char c) {
            return isLetter(c) || (c >= '0' && c <= '9') || c == '-' || c == ':';
        }
    }

    private static String cap(String current, String more) {
        if (current.length() >= MAX_LABEL) return current;
        String joined = current + more;
        return joined.length() > MAX_LABEL ? joined.substring(0, MAX_LABEL) : joined;
    }

    private static void cap(StringBuilder sb, String more) {
        if (sb.length() < MAX_LABEL) sb.append(more, 0, Math.min(more.length(), MAX_LABEL - sb.length()));
    }

    public static Page parse(URL url, String html) {
        Page page = new Page(url);
        StringBuilder scripts = new StringBuilder();
        Scanner scanner = new Scanner(html, scripts);

        Map<String, Form> formsById = new HashMap<>();
        Map<String, String> labelsById = new HashMap<>();
        Form form = null;
        Field textTarget = null;      // button collecting its text
        Link link = null;
        Field labelled = null;        // input wrapped inside the current <label>
        StringBuilder label = null;
        String labelFor = null;
        boolean inTitle = false;
        boolean titleDone = false;
        int svgDepth = 0;             // <title> inside an inline SVG is not the page title
        StringBuilder title = new StringBuilder();
        StringBuilder pageText = new StringBuilder();
        StringBuilder formText = new StringBuilder();
        Field select = null;
        Field trailing = null;        // checkbox/radio whose label is the text that follows it
        String[] option = null;
        StringBuilder optionText = null;

        Token tok;
        while ((tok = scanner.next()) != null) {
            if (tok.kind == Token.TEXT) {
                String text = decode(tok.text);
                if (text.trim().isEmpty()) continue;
                String t = text.replaceAll("\\s+", " ");
                pageText.append(t);
                if (form != null) formText.append(t);
                if (inTitle) cap(title, t);
                if (textTarget != null) textTarget.label = cap(textTarget.label, t);
                if (link != null) link.text = cap(link.text, t);
                if (label != null) cap(label, t);
                if (optionText != null) cap(optionText, t);
                if (trailing != null && label == null) trailing.label = cap(trailing.label, t);
                continue;
            }
            boolean closing = tok.kind == Token.END;
            String tag = tok.tag;
            Map<String, String> a = tok.attrs;

            switch (tag) {
                case "br": case "p": case "div": case "li": case "tr": case "td": case "label":
                case "button": case "select": case "textarea": case "form":
                    trailing = null;
                    break;
                default:
                    break;
            }
            switch (tag) {
                case "svg":
                    svgDepth = Math.max(0, svgDepth + (closing ? -1 : 1));
                    break;
                case "title":
                    if (closing) {
                        if (inTitle) titleDone = true;
                        inTitle = false;
                    } else if (svgDepth == 0 && !titleDone) {
                        inTitle = true;
                    }
                    break;
                case "meta":
                    if ("refresh".equalsIgnoreCase(a.getOrDefault("http-equiv", "").trim())) {
                        Matcher u = META_URL.matcher(a.getOrDefault("content", ""));
                        if (u.find()) page.refresh = u.group(1).trim();
                    }
                    break;
                case "form":
                    if (closing) {
                        if (form != null) form.text = formText.toString().trim();
                        form = null;
                    } else {
                        form = new Form(a);
                        formText.setLength(0);
                        page.forms.add(form);
                        if (!form.id.isEmpty()) formsById.put(form.id, form);
                    }
                    break;
                case "input":
                case "textarea": {
                    if (closing) break;
                    Field f = new Field(tag, a);
                    if (f.isSubmit() && f.value != null) f.label = cap("", f.value);
                    add(page, form, f);
                    if (label != null && labelled == null) labelled = f;
                    trailing = (label == null && (f.type.equals("checkbox") || f.type.equals("radio"))) ? f : null;
                    break;
                }
                case "button":
                    if (closing) {
                        textTarget = null;
                    } else {
                        Field f = new Field(tag, a);
                        add(page, form, f);
                        textTarget = f;
                    }
                    break;
                case "select":
                    if (closing) {
                        if (option != null && option[0] == null && optionText != null) option[0] = optionText.toString().trim();
                        option = null;
                        optionText = null;
                        select = null;
                    } else {
                        select = new Field(tag, a);
                        add(page, form, select);
                    }
                    break;
                case "option":
                    if (option != null && select != null && option[0] == null) option[0] = optionText.toString().trim();
                    if (closing) {
                        option = null;
                        optionText = null;
                    } else if (select != null) {
                        option = new String[]{a.get("value"), a.containsKey("selected") ? "1" : ""};
                        select.options.add(option);
                        optionText = new StringBuilder();
                    }
                    break;
                case "label":
                    if (closing) {
                        if (label != null) {
                            String lt = label.toString().trim();
                            if (labelFor != null && !labelFor.isEmpty()) labelsById.put(labelFor, lt);
                            else if (labelled != null) labelled.label = lt;
                        }
                        label = null;
                        labelled = null;
                        labelFor = null;
                    } else {
                        label = new StringBuilder();
                        labelFor = a.get("for");
                    }
                    break;
                case "a":
                    if (closing) {
                        link = null;
                    } else if (a.containsKey("href")) {
                        link = new Link(a.get("href"));
                        page.links.add(link);
                    }
                    break;
                case "br": case "p": case "div": case "li": case "tr": case "h1": case "h2": case "h3":
                    pageText.append(' ');
                    if (form != null) formText.append(' ');
                    break;
                default:
                    break;
            }
        }
        if (form != null) form.text = formText.toString().trim();

        // Attach labels given with for="id", and fields that point at a form with form="id".
        List<Field> all = new ArrayList<>(page.looseFields);
        for (Form f : page.forms) all.addAll(f.fields);
        for (Field f : all) {
            if (!f.id.isEmpty() && labelsById.containsKey(f.id) && f.label.isEmpty()) f.label = labelsById.get(f.id);
            f.label = f.label.trim();
            if (f.label.endsWith("*") || f.hint.endsWith("*")) f.required = true;
        }
        for (Field f : new ArrayList<>(page.looseFields)) {
            Form target = formsById.get(f.formAttr);
            if (target != null) {
                target.fields.add(f);
                page.looseFields.remove(f);
            }
        }
        for (Field f : all) {
            if (f.tag.equals("select")) {
                for (String[] o : f.options) if (o[0] == null) o[0] = "";
            }
        }

        page.scripts = scripts.toString();
        for (Field f : all) f.onclick = expandCalls(f.onclick, page.scripts);

        page.title = title.toString().trim();
        page.text = pageText.toString().replaceAll("\\s+", " ").trim();
        if (page.refresh == null) {
            // Only scripts that run on their own: code inside named functions runs only when
            // something calls it (e.g. a "Decline" button), so it is not a redirect.
            Matcher j = JS_REDIRECT.matcher(withoutNamedFunctions(page.scripts));
            if (j.find()) page.refresh = j.group(1) != null ? j.group(1) : j.group(2);
        }
        return page;
    }

    private static final Pattern NAMED_FUNCTION = Pattern.compile(
            "function\\s+([A-Za-z_$][\\w$]*)\\s*\\([^)]{0,500}\\)\\s*\\{");

    static String withoutNamedFunctions(String scripts) {
        StringBuilder out = new StringBuilder();
        Matcher m = NAMED_FUNCTION.matcher(scripts);
        int pos = 0;
        while (pos < scripts.length() && m.find(pos)) {
            out.append(scripts, pos, m.start());
            pos = skipBlock(scripts, m.end());
        }
        if (pos < scripts.length()) out.append(scripts, pos, scripts.length());
        return out.toString();
    }

    /** Given the index just after '{', returns the index just after the matching '}'. */
    private static int skipBlock(String s, int i) {
        int depth = 1;
        while (i < s.length() && depth > 0) {
            char c = s.charAt(i++);
            if (c == '{') depth++; else if (c == '}') depth--;
        }
        return i;
    }

    private static final Pattern CALL = Pattern.compile("([A-Za-z_$][\\w$]{0,100})\\s*\\(");
    private static final int MAX_CALLS = 8;
    private static final Pattern LITERAL = Pattern.compile(
            "\\s*('[^'\\\\]{0,500}'|\"[^\"\\\\]{0,500}\"|-?\\d{1,20}(?:\\.\\d{1,20})?|true|false)\\s*([,)])");

    /** Stands in for a function parameter whose argument is not a plain literal. */
    public static final String UNKNOWN = "__unknown_argument__";

    /**
     * onclick="sb('1')" -> also include the body of function sb from the page, with its
     * parameters replaced by the literal arguments, e.g. "answer.value = val" becomes
     * "answer.value = '1'". A parameter we cannot read becomes {@link #UNKNOWN}.
     */
    static String expandCalls(String onclick, String scripts) {
        if (onclick.isEmpty() || scripts.isEmpty()) return onclick;
        StringBuilder out = new StringBuilder(onclick);
        java.util.Set<String> seen = new java.util.HashSet<>();
        Matcher m = CALL.matcher(onclick);
        while (m.find() && seen.size() < MAX_CALLS) {
            if (!seen.add(m.group(1))) continue;
            String body = functionBody(scripts, m.group(1), literalArgs(onclick, m.end()));
            if (body != null) out.append(';').append(body);
        }
        return out.toString();
    }

    /** The arguments of a call whose '(' ends at {@code from}, if every one is a literal. */
    static List<String> literalArgs(String s, int from) {
        List<String> args = new ArrayList<>();
        Matcher a = LITERAL.matcher(s);
        int pos = from;
        if (s.startsWith(")", skipSpace(s, pos))) return args;
        while (args.size() < 16 && a.find(pos) && a.start() == pos) {
            args.add(a.group(1));
            pos = a.end();
            if (a.group(2).equals(")")) return args;
        }
        return null;
    }

    private static int skipSpace(String s, int i) {
        while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
        return i;
    }

    private static String functionBody(String scripts, String name, List<String> args) {
        Matcher m = Pattern.compile("function\\s+" + Pattern.quote(name) + "\\s*\\(([^)]{0,500})\\)\\s*\\{").matcher(scripts);
        if (!m.find()) return null;
        int end = skipBlock(scripts, m.end());
        String body = scripts.substring(m.end(), Math.max(m.end(), end - 1));
        String[] params = m.group(1).split(",");
        for (int i = 0; i < params.length; i++) {
            String p = params[i].trim();
            if (!p.matches("[A-Za-z_$][\\w$]{0,100}")) continue;
            String arg = args != null && i < args.size() ? args.get(i) : UNKNOWN;
            body = Pattern.compile("(?<![\\w$.])" + Pattern.quote(p) + "(?![\\w$])")
                    .matcher(body).replaceAll(Matcher.quoteReplacement(arg));
        }
        return body;
    }

    private static void add(Page page, Form form, Field f) {
        if (form != null) form.fields.add(f); else page.looseFields.add(f);
    }

    private static final Pattern ENTITY = Pattern.compile("&(#x?[0-9a-fA-F]+|[a-zA-Z]+);");
    private static final Map<String, String> NAMED = new HashMap<>();
    static {
        String[] kv = {"amp", "&", "lt", "<", "gt", ">", "quot", "\"", "apos", "'", "nbsp", " "};
        for (int i = 0; i < kv.length; i += 2) NAMED.put(kv[i], kv[i + 1]);
    }

    static String decode(String s) {
        if (s.indexOf('&') < 0) return s;
        Matcher m = ENTITY.matcher(s);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            String e = m.group(1);
            String r;
            try {
                if (e.startsWith("#x") || e.startsWith("#X")) r = new String(Character.toChars(Integer.parseInt(e.substring(2), 16)));
                else if (e.startsWith("#")) r = new String(Character.toChars(Integer.parseInt(e.substring(1))));
                else r = NAMED.getOrDefault(e.toLowerCase(Locale.ROOT), m.group());
            } catch (IllegalArgumentException ex) {
                r = m.group();
            }
            m.appendReplacement(out, Matcher.quoteReplacement(r));
        }
        m.appendTail(out);
        return out.toString();
    }
}
