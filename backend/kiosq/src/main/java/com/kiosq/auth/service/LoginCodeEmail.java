package com.kiosq.auth.service;

import com.kiosq.auth.entity.LoginCode.Purpose;

/**
 * The sign-in code email. Table layout and inline styles only, because email apps ignore external CSS and most web
 * fonts. The look follows the rest of Kiosq: paper background, white card, 2px ink border, green for the reassurance.
 *
 * <p>Easy to copy: the code is six digits with no spaces or dashes in one element, with {@code user-select: all} so a
 * tap or double click selects all of it, and it also leads the subject so a phone notification shows it. The mail has
 * no links or buttons, so there is nothing to imitate. It never names the seller, the store or any account detail.
 */
final class LoginCodeEmail {

    private static final String FONT = "'Plus Jakarta Sans',Arial,Helvetica,sans-serif";
    private static final String MONO = "'SFMono-Regular',Menlo,Consolas,'Liberation Mono',monospace";
    private static final String INK = "#0A0A0A";
    private static final String MINUTES = "10";

    private LoginCodeEmail() {
    }

    static String subject(String code) {
        return requireCode(code) + " is your Kiosq code";
    }

    static String html(String code, Purpose purpose) {
        requireCode(code);
        Copy copy = Copy.of(purpose);
        return "<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<meta name=\"color-scheme\" content=\"light\"><title>Kiosq</title></head>"
                + "<body style=\"margin:0;padding:0;background:#FAFAFA\">"
                // Preview line shown next to the subject in the inbox list.
                + "<div style=\"display:none;max-height:0;overflow:hidden;opacity:0;color:transparent\">"
                + "Your code is " + code + ". It works for " + MINUTES + " minutes.</div>"
                + "<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" "
                + "style=\"background:#FAFAFA\"><tr><td align=\"center\" style=\"padding:24px 12px\">"
                + "<table role=\"presentation\" width=\"480\" cellpadding=\"0\" cellspacing=\"0\" "
                + "style=\"width:100%;max-width:480px;background:#FFFFFF;border:2px solid " + INK
                + ";border-radius:16px\">"
                // Header
                + "<tr><td style=\"padding:18px 24px;border-bottom:2px solid " + INK + ";font-family:" + FONT
                + ";font-size:22px;font-weight:800;color:" + INK + "\">Kiosq</td></tr>"
                // Heading and instruction
                + "<tr><td style=\"padding:28px 24px 8px 24px;font-family:" + FONT + ";color:" + INK + "\">"
                + "<div style=\"font-size:22px;line-height:1.3;font-weight:800\">" + copy.heading + "</div>"
                + "<div style=\"padding-top:10px;font-size:16px;line-height:1.5\">" + copy.line + " It works for "
                + MINUTES + " minutes.</div></td></tr>"
                // The code
                + "<tr><td style=\"padding:16px 24px 4px 24px\">"
                + "<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\"><tr>"
                + "<td align=\"center\" style=\"background:#FAFAFA;border:2px solid " + INK
                + ";border-radius:12px;padding:18px 8px\">"
                + "<span style=\"font-family:" + MONO + ";font-size:38px;line-height:1.1;font-weight:800;"
                + "letter-spacing:8px;color:" + INK + ";-webkit-user-select:all;user-select:all\">" + code
                + "</span></td></tr></table></td></tr>"
                + "<tr><td align=\"center\" style=\"padding:8px 24px 4px 24px;font-family:" + FONT
                + ";font-size:13px;color:#555555\">Touch and hold, or double-click, the code to copy it.</td></tr>"
                // Reassurance
                + "<tr><td style=\"padding:16px 24px 8px 24px\"><table role=\"presentation\" width=\"100%\" "
                + "cellpadding=\"0\" cellspacing=\"0\"><tr><td style=\"background:#DCFCE7;border-radius:12px;"
                + "padding:12px 14px;font-family:" + FONT + ";font-size:14px;line-height:1.4;font-weight:700;"
                + "color:#15803D\">&#10003; Only type this code into Kiosq.</td></tr></table></td></tr>"
                // Footer
                + "<tr><td style=\"padding:16px 24px 24px 24px;font-family:" + FONT
                + ";font-size:12px;line-height:1.5;color:#555555\">Did not ask for this? Ignore this email. "
                + "Nobody can sign in without the code. Kiosq will never ask you for this code by phone, chat or "
                + "email.</td></tr>"
                + "</table></td></tr></table></body></html>";
    }

    static String text(String code, Purpose purpose) {
        requireCode(code);
        Copy copy = Copy.of(purpose);
        return copy.heading + "\n\n"
                + code + "\n\n"
                + copy.line + " It works for " + MINUTES + " minutes.\n\n"
                + "Only type this code into Kiosq.\n\n"
                + "Did not ask for this? Ignore this email. Nobody can sign in without the code. "
                + "Kiosq will never ask you for this code by phone, chat or email.\n";
    }

    /** A code is exactly six digits. Anything else is a programming error, and it keeps markup out of the HTML. */
    private static String requireCode(String code) {
        if (code == null || !code.matches("[0-9]{6}")) {
            throw new IllegalArgumentException("A login code is exactly six digits");
        }
        return code;
    }

    private record Copy(String heading, String line) {
        static Copy of(Purpose purpose) {
            return purpose == Purpose.STEP_UP
                    ? new Copy("Confirm it is you",
                            "You asked to change your payout details. Enter this code in Kiosq to confirm.")
                    : new Copy("Your sign-in code", "Enter this code in Kiosq to sign in.");
        }
    }
}
