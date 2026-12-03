package io.github.vinnyyv.queryforge.trace;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TraceServiceRecentTest {

    private final TraceRepository traces = mock(TraceRepository.class);
    private final TraceStepRepository steps = mock(TraceStepRepository.class);
    private final TraceService service = new TraceService(traces, steps);

    @Test
    void clampsLimitToSaneRange() {
        when(traces.findAllByOrderByIdDesc(any(Pageable.class))).thenReturn(List.of());
        service.listRecent(10_000);
        verify(traces).findAllByOrderByIdDesc(PageRequest.of(0, 200));
        service.listRecent(0);
        verify(traces).findAllByOrderByIdDesc(PageRequest.of(0, 1));
        assertThat(service.listRecent(50)).isEmpty();
    }
}
