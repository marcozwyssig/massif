package info.zwyssig.massif.login;

/** Tells who makes the current request. The same for a browser session, a token and a client certificate. */
public interface CurrentCaller {

    Caller current();
}
