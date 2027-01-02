package info.zwyssig.massif.login;

/**
 * As a bean of the product: gets every attempt to sign in and keeps it where the product wants. It is called while the
 * person waits. If it fails, the log says so and the sign-in goes on.
 *
 * <p>A session is reported once. A token and a certificate come with every request; they are reported the first time,
 * and again after an hour at the earliest.
 */
@FunctionalInterface
public interface SignInListener {

    void attempted(SignInAttempt attempt);
}
