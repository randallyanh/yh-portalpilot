// SPDX-License-Identifier: Apache-2.0
// Copyright The PortalPilot Authors

package io.github.randallyanh.portalpilot.core;

import static org.junit.Assert.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

/**
 * Runs every login page in src/test/resources/portals against the decision rules.
 * The expected result for each page is in cases.txt. To add a real page, save it there
 * (remove personal details first) and add a line.
 */
public class PortalCorpusTest {

    @Test
    public void everyPageInTheCorpus() throws Exception {
        List<String> failures = new ArrayList<>();
        int cases = 0;
        try (BufferedReader r = reader("portals/cases.txt")) {
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                cases++;
                String[] p = line.split("\\s*\\|\\s*");
                String problem = check(p);
                if (problem != null) failures.add(p[0] + ": " + problem);
            }
        }
        assertTrue("no cases found", cases > 0);
        assertTrue(failures.size() + " of " + cases + " pages wrong:\n  " + String.join("\n  ", failures),
                failures.isEmpty());
    }

    private String check(String[] p) throws IOException {
        String html = read("portals/" + p[0]);
        Planner.Verdict v = Planner.plan(Html.parse(new URL(p[1]), html));
        String expected = p[2];
        if (expected.startsWith("block:")) {
            String want = expected.substring(6);
            if (v.ok()) return "expected " + want + " but would submit " + v.plan;
            return v.blocker.name().equals(want) ? null : "expected " + want + " but got " + v.blocker;
        }
        if (!v.ok()) return "expected " + expected + " but got " + v.blocker;
        String[] e = expected.split(" ", 2);
        if (!v.plan.method.equals(e[0]) || !v.plan.url.toString().startsWith(e[1])) {
            return "expected " + expected + " but got " + v.plan;
        }
        String all = URLDecoder.decode(v.plan.url + " " + (v.plan.body == null ? "" : v.plan.body), "UTF-8");
        for (int i = 3; i < p.length; i++) {
            String want = p[i].substring(1);
            boolean has = all.contains(want);
            if (p[i].startsWith("+") && !has) return "missing '" + want + "' in " + v.plan;
            if (p[i].startsWith("-") && has) return "should not contain '" + want + "' in " + v.plan;
        }
        return null;
    }

    private static BufferedReader reader(String name) {
        InputStream in = PortalCorpusTest.class.getClassLoader().getResourceAsStream(name);
        if (in == null) throw new IllegalStateException("missing resource " + name);
        return new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
    }

    private static String read(String name) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = reader(name)) {
            String l;
            while ((l = r.readLine()) != null) sb.append(l).append('\n');
        }
        return sb.toString();
    }
}
