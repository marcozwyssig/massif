package info.zwyssig.massif.login;

/**
 * As a bean of the product: this application runs open, without anybody signing in. For development and for tests. It
 * has to be said, so that a forgotten setting never opens an application.
 */
public record WithoutLogin() {
}
