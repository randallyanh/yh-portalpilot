// SPDX-License-Identifier: Apache-2.0
// Copyright The PortalPilot Authors

package io.github.randallyanh.portalpilot.core;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.net.URL;

import org.junit.Test;

/** A hostile network can serve any bytes as its "login page". Parsing must stay fast and never throw. */
public class RobustnessTest {

    private static long parseMillis(String html) throws Exception {
        long t = System.nanoTime();
        Html.Page p = Html.parse(new URL("http://gw/"), html);
        assertNotNull(Planner.plan(p));
        return (System.nanoTime() - t) / 1_000_000;
    }

    private static String repeat(String s, int n) {
        StringBuilder sb = new StringBuilder(s.length() * n);
        for (int i = 0; i < n; i++) sb.append(s);
        return sb.toString();
    }

    @Test(timeout = 5000)
    public void unterminatedTagsAndQuotes() throws Exception {
        assertTrue(parseMillis("<div " + repeat("a ", 50_000)) < 2000);
        assertTrue(parseMillis("<input value=\"" + repeat("x", 200_000)) < 2000);
        assertTrue(parseMillis(repeat("<a b=", 40_000)) < 2000);
        assertTrue(parseMillis(repeat("<a href='x' ", 20_000)) < 2000);
    }

    @Test(timeout = 5000)
    public void hugeAndDeeplyNested() throws Exception {
        assertTrue(parseMillis(repeat("<div><span>", 50_000) + "<form><input type=submit value=Accept></form>") < 3000);
        assertTrue(parseMillis("<script>" + repeat("function f(){", 20_000)) < 2000);
        assertTrue(parseMillis("<!--" + repeat("-", 100_000)) < 2000);
    }

    @Test(timeout = 5000)
    public void onclickWithManyCallsAndBrokenEntities() throws Exception {
        String page = "<script>function a(){ document.forms[0].x.value='1'; a(); }</script>"
                + "<form><input type=hidden name=x value=0>"
                + "<input type=button value=Accept onclick=\"" + repeat("a();", 2_000) + "submit()\"></form>"
                + repeat("&#99999999999;&#xZZ;&bogus;", 5_000);
        assertTrue(parseMillis(page) < 3000);
    }

    @Test
    public void garbageNeverThrows() throws Exception {
        java.util.Random r = new java.util.Random(42);
        String alphabet = "<>/=\"' abcdefxyz-_:&#;\n\tformnputbtsla";
        for (int i = 0; i < 300; i++) {
            StringBuilder sb = new StringBuilder();
            for (int j = 0; j < 2000; j++) sb.append(alphabet.charAt(r.nextInt(alphabet.length())));
            parseMillis(sb.toString());
        }
    }
}
