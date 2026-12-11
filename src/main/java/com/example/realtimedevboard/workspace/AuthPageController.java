package com.example.realtimedevboard.workspace;

import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.util.HtmlUtils;

import java.io.IOException;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Serves the Log in, Register and Join as a guest pages (src/main/resources/auth/*.html).
 * They are not plain static files because the log-in form needs the CSRF token rendered into it
 * (the same thing Spring Security's generated login page did). Asking for the token here also makes
 * Spring Security issue the XSRF-TOKEN cookie.
 */
@Controller
class AuthPageController {

    @GetMapping(value = "/login", produces = MediaType.TEXT_HTML_VALUE)
    @ResponseBody
    String login(CsrfToken csrf) throws IOException {
        return render("auth/login.html", csrf);
    }

    @GetMapping(value = "/register", produces = MediaType.TEXT_HTML_VALUE)
    @ResponseBody
    String register(CsrfToken csrf) throws IOException {
        return render("auth/register.html", csrf);
    }

    @GetMapping(value = "/join", produces = MediaType.TEXT_HTML_VALUE)
    @ResponseBody
    String join(CsrfToken csrf) throws IOException {
        return render("auth/join.html", csrf);
    }

    private static String render(String page, CsrfToken csrf) throws IOException {
        String html = new ClassPathResource(page).getContentAsString(UTF_8);
        return html.replace("{{CSRF}}", HtmlUtils.htmlEscape(csrf.getToken()));
    }
}
