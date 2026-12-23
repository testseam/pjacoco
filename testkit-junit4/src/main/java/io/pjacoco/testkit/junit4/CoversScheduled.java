package io.pjacoco.testkit.junit4;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a test (or every test of a class) as exercising scheduled work: a Spring {@code @Scheduled}
 * method or a Quartz job that the scheduler, not the test, starts.
 *
 * <p>A scheduled execution carries no test id, so the agent captures it separately
 * ({@code scheduleCapture=true}) and gives its coverage to the tests whose time window it falls in.
 * By default only tests marked with this annotation take it; an unmarked test is unaffected. The test
 * must itself wait until the scheduled work has happened (for example with Awaitility): an execution
 * that starts after the test ends is not part of it.
 *
 * <p>Two marked tests whose windows overlap both receive an execution that ran while both were
 * active. If that matters, keep such tests from running at the same time, for example with
 * a lock shared by those tests.
 *
 * <p>Honoured by {@link PjacocoRule}, by {@link PjacocoInProcessRule} and by the agent's automatic JUnit 4
 * handling, which needs no rule.
 *
 * <pre>{@code
 * @CoversScheduled
 * @Test
 * public void expiredOrdersAreCancelledByTheNightlyJob() {
 *     createExpiredOrder();
 *     await().untilAsserted(() -> assertThat(orderStatus()).isEqualTo(CANCELLED));
 * }
 * }</pre>
 */
@Documented
@Inherited
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD})
public @interface CoversScheduled {
}
