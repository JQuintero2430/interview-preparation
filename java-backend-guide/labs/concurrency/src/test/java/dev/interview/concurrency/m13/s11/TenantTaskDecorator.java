package dev.interview.concurrency.m13.s11;

import java.util.List;
import org.springframework.core.task.TaskDecorator;

// The same capture-and-restore as SnapshotExecutor, in the shape Spring's executors accept.
public class TenantTaskDecorator implements TaskDecorator {

    @Override
    public Runnable decorate(Runnable task) {
        return CapturedContext.capture(List.of(RequestTenant.SLOT)).wrap(task);
    }
}
