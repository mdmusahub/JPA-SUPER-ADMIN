package io.github.mdmusahub.jpaadmin.web;

import io.github.mdmusahub.jpaadmin.storage.UploadCleanupService;
import io.github.mdmusahub.jpaadmin.web.view.PageChrome;
import io.github.mdmusahub.jpaadmin.web.view.PageChrome.Breadcrumb;
import io.github.mdmusahub.jpaadmin.web.view.UploadCleanupView;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.ModelAndView;

/** Internal session-bound upload maintenance. The console chain requires ROLE_JPA_ADMIN and CSRF on POST. */
@Controller
public final class UploadCleanupController {
    private static final String PATH = "/uploads/cleanup";
    private static final String OWNER = UploadCleanupController.class.getName() + ".owner";
    private final UploadCleanupService cleanup;
    private final ConsoleChromeFactory chromeFactory;
    private final ConsoleViews views;
    private final BasePath base;

    public UploadCleanupController(UploadCleanupService cleanup, ConsoleChromeFactory chromeFactory,
                                   ConsoleViews views, BasePath base) {
        this.cleanup = cleanup;
        this.chromeFactory = chromeFactory;
        this.views = views;
        this.base = base;
    }

    @GetMapping(PATH)
    public ModelAndView page(HttpServletRequest request) {
        PageChrome chrome = chromeFactory.chrome(request, List.of(
                new Breadcrumb("Dashboard", base.value()), new Breadcrumb("Upload cleanup", null)));
        return views.page(request, UploadCleanupView.TEMPLATE, chrome, cleanup.current(owner(request.getSession())));
    }

    @PostMapping(PATH + "/preview")
    public ModelAndView preview(HttpServletRequest request) {
        if (!cleanup.preview(owner(request.getSession()))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        return ConsoleRedirect.to(base, base.link(PATH));
    }

    @PostMapping(PATH + "/confirm")
    public ModelAndView confirm(HttpServletRequest request) {
        if (request.getQueryString() != null || !cleanup.confirm(owner(request.getSession()), single(request, "confirmationToken"),
                "yes".equals(single(request, "acknowledge")))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return ConsoleRedirect.to(base, base.link(PATH));
    }

    private static String single(HttpServletRequest request, String name) {
        String[] values = request.getParameterValues(name);
        return values != null && values.length == 1 ? values[0] : null;
    }

    private static UUID owner(HttpSession session) {
        synchronized (session) {
            if (session.getAttribute(OWNER) instanceof UUID id) {
                return id;
            }
            UUID id = UUID.randomUUID();
            session.setAttribute(OWNER, id);
            return id;
        }
    }
}
