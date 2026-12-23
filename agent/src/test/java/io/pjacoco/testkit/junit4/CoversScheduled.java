package io.pjacoco.testkit.junit4;

import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/** Stand-in with the name the agent looks for; the agent does not depend on the testkit. */
@Inherited
@Retention(RetentionPolicy.RUNTIME)
public @interface CoversScheduled {
}
