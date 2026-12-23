import org.junit.Test;

/** Adapts the repository's existing standalone JVM regression suites to Gradle/JUnit. */
public class RegressionHarnessTest {

    @Test
    public void textUtilitiesRegressionSuite() {
        TextUtilTest.main(new String[0]);
    }

    @Test
    public void phoneticMatchingRegressionSuite() {
        PhoneticTest.main(new String[0]);
    }
}
