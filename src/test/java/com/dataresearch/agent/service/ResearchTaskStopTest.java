package com.dataresearch.agent.service;

import com.dataresearch.agent.Node.ResearchPlanNode.ResearchTask;
import com.dataresearch.agent.context.ConversationEventStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class ResearchTaskStopTest {
    @Test
    @Timeout(10)
    void stopDuringLocalCallDrainsWorkerAndPreventsFollowingWebCall() throws Exception {
        CountDownLatch localStarted = new CountDownLatch(1);
        CountDownLatch releaseLocal = new CountDownLatch(1);
        AtomicBoolean stopped = new AtomicBoolean();
        HybridRetrievalService local = mock(HybridRetrievalService.class);
        AiSearchService web = mock(AiSearchService.class);
        when(local.search(anyString())).thenAnswer(call -> {
            localStarted.countDown();
            assertTrue(releaseLocal.await(5, TimeUnit.SECONDS));
            return null;
        });
        ResearchStopStore stops = mock(ResearchStopStore.class);
        doAnswer(call -> {
            if (stopped.get()) throw new ResearchStopStore.Stopped(call.getArgument(0), call.getArgument(1));
            return null;
        }).when(stops).check(anyString(), anyString());
        ResearchTaskScheduler scheduler = new ResearchTaskScheduler(local, web,
                mock(ResearchTaskQueryBuilder.class), mock(ConversationEventStore.class),
                mock(ResearchTaskEvidenceEvaluator.class), 1, 0, 2, null, null, stops);
        FutureTask<List<ResearchTaskScheduler.ResearchFinding>> execution = new FutureTask<>(() ->
                scheduler.execute(List.of(new ResearchTask("T1", "question", "BOTH", List.of(), "criterion")),
                        "thread", "turn"));
        Thread caller = new Thread(execution, "stop-test-caller");
        try {
            caller.start();
            assertTrue(localStarted.await(3, TimeUnit.SECONDS));
            stopped.set(true);
            assertThrows(TimeoutException.class, () -> execution.get(200, TimeUnit.MILLISECONDS));
            releaseLocal.countDown();
            assertInstanceOf(ResearchStopStore.Stopped.class,
                    assertThrows(ExecutionException.class, () -> execution.get(3, TimeUnit.SECONDS)).getCause());
            verifyNoInteractions(web);
        }
        finally {
            releaseLocal.countDown();
            scheduler.shutdown();
            caller.join(3000);
        }
    }
}
