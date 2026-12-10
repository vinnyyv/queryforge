package io.github.vinnyyv.queryforge.trace;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
        service.listRecent(10_000, null);
        verify(traces).findAllByOrderByIdDesc(PageRequest.of(0, 200));
        service.listRecent(0, null);
        verify(traces).findAllByOrderByIdDesc(PageRequest.of(0, 1));
        assertThat(service.listRecent(50, null)).isEmpty();
    }

    @Test
    void demoVisitorOnlySeesOwnTraces() {
        when(traces.findByVisitorIdOrderByIdDesc(any(), any(Pageable.class))).thenReturn(List.of());
        service.listRecent(50, "v1");
        verify(traces).findByVisitorIdOrderByIdDesc("v1", PageRequest.of(0, 50));
    }

    @Test
    void anotherVisitorsTraceIsNotFound() {
        TraceEntity t = new TraceEntity("c1", "owner", "q", true, "a", "SELECT 1", 5);
        when(traces.findById(7L)).thenReturn(Optional.of(t));
        assertThatThrownBy(() -> service.getTrace(7L, "intruder")).isInstanceOf(TraceNotFoundException.class);
    }
}
