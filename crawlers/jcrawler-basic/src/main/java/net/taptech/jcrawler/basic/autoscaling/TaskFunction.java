package net.taptech.jcrawler.basic.autoscaling;

/** The unit of work an {@link AutoscaledPool} runs. */
@FunctionalInterface
public interface TaskFunction {
    void run(String taskId) throws Exception;
}
