// SPDX-License-Identifier: Apache-2.0
// Copyright The PortalPilot Authors

package io.github.randallyanh.portalpilot;

import static org.junit.Assert.assertEquals;

import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

import io.github.randallyanh.portalpilot.core.Html;

/** The parts of the app layer that do not need a phone. */
public class PureLogicTest {

    @Test
    public void charsetFromHeaderThenMetaThenUtf8() throws Exception {
        byte[] gbk = "<meta charset=\"gb2312\"><title>免费上网</title>".getBytes("GBK");
        assertEquals("GBK", Http.charset("text/html", gbk).name());
        assertEquals("免费上网", Html.parse(new URL("http://gw/"), new String(gbk, Http.charset(null, gbk))).title);
        byte[] meta = "<meta http-equiv='Content-Type' content='text/html; charset=Big5'>".getBytes(StandardCharsets.US_ASCII);
        assertEquals("Big5", Http.charset(null, meta).name());
        assertEquals("ISO-8859-1", Http.charset("text/html; charset=iso-8859-1", gbk).name());
        assertEquals("UTF-8", Http.charset(null, "<p>hi</p>".getBytes(StandardCharsets.US_ASCII)).name());
        assertEquals("UTF-8", Http.charset("text/html; charset=bogus-xyz", new byte[0]).name());
    }

    @Test
    public void pageKeyUsesTitleOrFormAddress() throws Exception {
        Html.Page titled = Html.parse(new URL("https://gw.example:1003/fgtauth?abc"), "<title> Terms  and Disclaimer </title>");
        assertEquals("gw.example:1003|Terms and Disclaimer", Engine.key(titled));
        Html.Page untitled = Html.parse(new URL("http://192.168.1.1/"), "<form action='/cgi-bin/accept'></form>");
        assertEquals("192.168.1.1|/cgi-bin/accept", Engine.key(untitled));
    }

    @Test
    public void sessionLengthIsMedianOfRecentSessions() {
        List<Store.Event> ev = new ArrayList<>();
        long t = 1_000_000_000L;
        long[] lengths = {118, 120, 122, 300, 119};   // minutes; one outlier
        for (long m : lengths) {
            ev.add(new Store.Event(t, "k", Store.SIGNED_IN, ""));
            t += m * 60_000;
            ev.add(new Store.Event(t, "k", Store.DETECTED, ""));
            t += 10_000;
        }
        assertEquals(120 * 60_000L, Store.sessionLength(ev, "k"));
        assertEquals(-1, Store.sessionLength(ev, "other"));
        assertEquals(5, Store.count(ev, "k", Store.SIGNED_IN));
    }
}
