// SPDX-License-Identifier: Apache-2.0
// Copyright The PortalPilot Authors

package io.github.randallyanh.portalpilot.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.net.URL;

import org.junit.Test;

/** Login pages modelled on the kinds found in libraries, cafés, airports and hotels. */
public class PlannerTest {

    private static Planner.Verdict plan(String url, String html) throws Exception {
        return Planner.plan(Html.parse(new URL(url), html));
    }

    @Test
    public void gatewayDisclaimerWithScriptSetAnswer() throws Exception {
        String html = "<html><head><title>Terms and Disclaimer Agreement</title></head><body>"
                + "<form action=\"/fgtauth\" method=\"post\">"
                + "<input type=\"hidden\" name=\"4Tredir\" value=\"http://www.google.com/\">"
                + "<input type=\"hidden\" name=\"magic\" value=\"0a1b2c3d\">"
                + "<input type=\"hidden\" name=\"answer\" value=\"0\">"
                + "<p>Please read the acceptable use policy.</p>"
                + "<input type=\"button\" value=\"Accept\" onclick=\"document.forms[0].answer.value='1';document.forms[0].submit()\">"
                + "<input type=\"button\" value=\"Decline\" onclick=\"document.forms[0].answer.value='0';document.forms[0].submit()\">"
                + "</form></body></html>";
        Planner.Verdict v = plan("https://10.46.15.1:1003/fgtauth?0a1b2c3d", html);
        assertTrue(v.ok());
        assertEquals("POST", v.plan.method);
        assertEquals("https://10.46.15.1:1003/fgtauth", v.plan.url.toString());
        assertTrue(v.plan.body, v.plan.body.contains("magic=0a1b2c3d"));
        assertTrue(v.plan.body, v.plan.body.contains("answer=1"));
        assertFalse(v.plan.body, v.plan.body.contains("Decline"));
    }

    @Test
    public void ticksTermsButNotMarketing() throws Exception {
        String html = "<title>Free Library Wi-Fi</title><form method=post action='connect.php'>"
                + "<input type=hidden name=mac value='aa:bb'>"
                + "<label><input type=checkbox name=terms value=yes> I agree to the Terms and Conditions</label>"
                + "<label><input type=checkbox name=news value=1> Send me the library newsletter</label>"
                + "<button type=submit>Connect</button></form>";
        Planner.Verdict v = plan("http://portal.example.org/", html);
        assertTrue(v.ok());
        assertTrue(v.plan.body, v.plan.body.contains("terms=yes"));
        assertFalse(v.plan.body, v.plan.body.contains("news="));
        assertEquals("http://portal.example.org/connect.php", v.plan.url.toString());
    }

    @Test
    public void continueLinkIsFollowed() throws Exception {
        String html = "<title>Welcome</title><p>By continuing you accept the terms.</p>"
                + "<a href='/terms.pdf'>Terms of use</a>"
                + "<a href='https://n42.network-auth.com/splash/grant?continue_url=http%3A%2F%2Fexample.com'>Continue to the Internet</a>";
        Planner.Verdict v = plan("https://n42.network-auth.com/splash/?mac=1", html);
        assertTrue(v.ok());
        assertEquals("GET", v.plan.method);
        assertTrue(v.plan.url.toString().contains("/splash/grant"));
    }

    @Test
    public void passwordPageNeedsThePerson() throws Exception {
        String html = "<title>Guest login</title><form method=post>"
                + "<input name=username placeholder='Username'><input type=password name=pw>"
                + "<input type=submit value='Log in'></form>";
        Planner.Verdict v = plan("http://hotspot.local/login", html);
        assertFalse(v.ok());
        assertEquals(Planner.Blocker.PASSWORD, v.blocker);
    }

    @Test
    public void emailPageNeedsThePerson() throws Exception {
        String html = "<form method=post><input type=email name=email required>"
                + "<input type=checkbox name=tos required> I accept the terms"
                + "<button>Get online</button></form>";
        Planner.Verdict v = plan("http://wifi.cafe.example/", html);
        assertFalse(v.ok());
        assertEquals(Planner.Blocker.PERSONAL_INFO, v.blocker);
    }

    @Test
    public void voucherPageNeedsThePerson() throws Exception {
        String html = "<form method=post><input type=text name=voucher_code required placeholder='Voucher code'>"
                + "<input type=submit value=Connect></form>";
        Planner.Verdict v = plan("http://10.0.0.1/", html);
        assertEquals(Planner.Blocker.ACCESS_CODE, v.blocker);
    }

    @Test
    public void searchBoxIsNotALoginForm() throws Exception {
        String html = "<form action='/search'><input name=q><input type=submit value=Search></form>";
        Planner.Verdict v = plan("http://example.com/", html);
        assertFalse(v.ok());
        assertEquals(Planner.Blocker.NO_ACTION, v.blocker);
    }

    @Test
    public void prefersFreeAcceptOverMemberLogin() throws Exception {
        String html = "<form method=post action='/member'><input name=user><input type=password name=p>"
                + "<input type=submit value='Member login'></form>"
                + "<form method=post action='/free'><input type=hidden name=t value=9>"
                + "<input type=submit value='Accept and connect'></form>";
        Planner.Verdict v = plan("http://gw.example/", html);
        assertTrue(v.ok());
        assertEquals("http://gw.example/free", v.plan.url.toString());
    }

    @Test
    public void chineseButton() throws Exception {
        String html = "<title>免费 Wi-Fi</title><form method='post' action='/auth'>"
                + "<input type='checkbox' name='agree' id='a'><label for='a'>我已阅读并同意《使用条款》</label>"
                + "<button type='submit'>同意并连接</button></form>";
        Planner.Verdict v = plan("http://192.168.1.1/portal", html);
        assertTrue(v.ok());
        assertTrue(v.plan.body, v.plan.body.contains("agree=on"));
    }

    @Test
    public void getFormReplacesQuery() throws Exception {
        String html = "<form action='/login?old=1' method='get'><input type=hidden name=token value='a b'>"
                + "<input type=submit name=go value='I agree'></form>";
        Planner.Verdict v = plan("http://gw.example/start", html);
        assertTrue(v.ok());
        assertEquals("http://gw.example/login?token=a+b&go=I+agree", v.plan.url.toString());
    }

    @Test
    public void metaRefreshAndScriptRedirectAreFound() throws Exception {
        Html.Page a = Html.parse(new URL("http://x/"), "<meta http-equiv='refresh' content='0; URL=http://gw/login?id=1'>");
        assertEquals("http://gw/login?id=1", a.refresh);
        Html.Page b = Html.parse(new URL("http://x/"), "<script>window.location.href = \"/portal?x=2\";</script>");
        assertEquals("/portal?x=2", b.refresh);
        assertNotNull(b.resolve(b.refresh));
    }

    @Test
    public void entitiesAndAttributesAreDecoded() throws Exception {
        Html.Page p = Html.parse(new URL("http://x/"),
                "<form action='/a?b=1&amp;c=2' method=POST><input type=hidden name=n value=\"x&quot;y\">"
                        + "<input type=submit value='Accept &amp; continue'></form>");
        assertEquals("/a?b=1&c=2", p.forms.get(0).action);
        assertEquals("x\"y", p.forms.get(0).fields.get(0).value);
        Planner.Verdict v = Planner.plan(p);
        assertTrue(v.ok());
        assertNull(v.blocker);
    }

    @Test
    public void titleIgnoresSvgAndDeclineScriptIsNotARedirect() throws Exception {
        Html.Page p = Html.parse(new URL("http://gw/"), "<html><head><title>Cafe WiFi</title>"
                + "<script>function decline(){ location.href='/logout'; }</script></head>"
                + "<body><svg><title>Close</title></svg></body></html>");
        assertEquals("Cafe WiFi", p.title);
        assertEquals(null, p.refresh);
        Html.Page q = Html.parse(new URL("http://gw/"),
                "<script>window.onload = function(){ window.location.href = '/portal'; };</script>");
        assertEquals("/portal", q.refresh);
    }

    @Test
    public void selfClosingWithSpaceAndUnclosedOption() throws Exception {
        Html.Page p = Html.parse(new URL("http://gw/"), "<form><input type=\"checkbox\" name=\"a\" / >"
                + "<select name=s><option value=1>One<option>Two</select><p>after</p></form>");
        assertEquals(2, p.forms.get(0).fields.size());
        Html.Field s = p.forms.get(0).fields.get(1);
        assertEquals("Two", s.options.get(1)[0]);
    }
}
