package com.kiosq.admin.service;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.web.util.HtmlUtils;

/**
 * Turns the admin's HTML into the email that is sent: fills in {{storeName}} and {{name}}, wraps a body fragment in the Kiosq
 * frame, and builds the plain-text version that mail filters like to see next to the HTML.
 */
final class CampaignEmailRenderer {

    private static final Pattern STORE_NAME = Pattern.compile("\\{\\{\\s*storeName\\s*}}");
    private static final Pattern NAME = Pattern.compile("\\{\\{\\s*name\\s*}}");
    private static final Pattern FULL_DOCUMENT = Pattern.compile("<\\s*html[\\s>]", Pattern.CASE_INSENSITIVE);
    private static final Pattern HIDDEN_BLOCKS =
            Pattern.compile("<\\s*(head|style)[^>]*>.*?<\\s*/\\s*\\1\\s*>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern LINK = Pattern.compile(
            "<a\\s[^>]*?href\\s*=\\s*[\"']([^\"']+)[\"'][^>]*>(.*?)</a>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern LINE_BREAKS =
            Pattern.compile("<\\s*br\\s*/?>|</\\s*(p|div|tr|h[1-6]|li|table)\\s*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern TAGS = Pattern.compile("<[^>]*>");

    private CampaignEmailRenderer() {
    }

    /** True when the admin pasted a complete HTML document. That is sent as written, with no Kiosq frame. */
    static boolean isFullDocument(String html) {
        return FULL_DOCUMENT.matcher(html).find();
    }

    /** First word of the seller's full name, on one line and short. "there" when there is no name. */
    static String firstName(String fullName) {
        if (fullName == null) {
            return "there";
        }
        String cleaned = fullName.replaceAll("\\p{Cntrl}", " ").trim();
        if (cleaned.isEmpty()) {
            return "there";
        }
        String first = cleaned.split("\\s+")[0];
        return first.length() > 40 ? first.substring(0, 40) : first;
    }

    /** The subject for one seller: {{name}} becomes the seller's first name, {{storeName}} the store name. */
    static String subject(String subject, String storeName, String firstName) {
        String s = NAME.matcher(subject).replaceAll(Matcher.quoteReplacement(firstName));
        return STORE_NAME.matcher(s).replaceAll(Matcher.quoteReplacement(storeName.replaceAll("\\p{Cntrl}", " ")));
    }

    private static String fill(String text, String storeName, String firstName, boolean escape) {
        String store = escape ? HtmlUtils.htmlEscape(storeName) : storeName;
        String name = escape ? HtmlUtils.htmlEscape(firstName) : firstName;
        String s = NAME.matcher(text).replaceAll(Matcher.quoteReplacement(name));
        return STORE_NAME.matcher(s).replaceAll(Matcher.quoteReplacement(store));
    }

    /** The final HTML for one seller. */
    static String html(String adminHtml, String storeName, String firstName, String supportEmail) {
        String filled = fill(adminHtml, storeName, firstName, true);
        if (isFullDocument(filled)) {
            return filled;
        }
        return "<!doctype html><html><body style=\"margin:0;padding:0;background:#FAFAFA\">"
                + "<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" style=\"background:#FAFAFA\">"
                + "<tr><td align=\"center\" style=\"padding:24px 12px\">"
                + "<table role=\"presentation\" width=\"560\" cellpadding=\"0\" cellspacing=\"0\" "
                + "style=\"width:100%;max-width:560px;background:#FFFFFF;border:2px solid #0A0A0A;border-radius:16px\">"
                + "<tr><td style=\"padding:18px 24px;border-bottom:2px solid #0A0A0A;font-family:Arial,sans-serif;"
                + "font-size:20px;font-weight:bold;color:#0A0A0A\">Kiosq</td></tr>"
                + "<tr><td style=\"padding:24px;font-family:Arial,sans-serif;font-size:16px;line-height:1.5;color:#0A0A0A\">"
                + filled
                + "</td></tr>"
                + "<tr><td style=\"padding:16px 24px;border-top:1px solid #E5E5E5;font-family:Arial,sans-serif;"
                + "font-size:12px;color:#555555\">You are getting this because you sell on Kiosq. "
                + "Questions? Write to " + HtmlUtils.htmlEscape(supportEmail) + "</td></tr>"
                + "</table></td></tr></table></body></html>";
    }

    /** Plain-text version of the final HTML. */
    static String text(String adminHtml, String storeName, String firstName) {
        String filled = fill(adminHtml, storeName, firstName, false);
        String s = HIDDEN_BLOCKS.matcher(filled).replaceAll("");
        s = LINK.matcher(s).replaceAll(m -> Matcher.quoteReplacement(m.group(2) + " (" + m.group(1) + ")"));
        s = LINE_BREAKS.matcher(s).replaceAll("\n");
        s = TAGS.matcher(s).replaceAll("");
        s = HtmlUtils.htmlUnescape(s);
        s = s.replaceAll("[ \\t]+", " ").replaceAll(" *\\n *", "\n").replaceAll("\\n{3,}", "\n\n");
        return s.trim();
    }
}
