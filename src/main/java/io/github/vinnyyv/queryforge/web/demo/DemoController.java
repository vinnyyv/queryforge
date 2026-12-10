package io.github.vinnyyv.queryforge.web.demo;

import io.github.vinnyyv.queryforge.config.DemoProperties;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** GET /api/demo: lets the UI show a "public demo" banner with the questions left today */
@RestController
public class DemoController {

    private final DemoGuard guard;
    private final DemoProperties props;

    public DemoController(DemoGuard guard, DemoProperties props) {
        this.guard = guard;
        this.props = props;
    }

    public record DemoStatus(boolean enabled, int remainingToday, int perIpPerHour) {
    }

    @GetMapping("/api/demo")
    public DemoStatus status() {
        return new DemoStatus(guard.enabled(), guard.remainingToday(), props.enabled() ? props.perIpPerHour() : -1);
    }
}
