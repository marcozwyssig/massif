package info.zwyssig.massif.openbao;

/**
 * What came of a request to OpenBao. Every outcome has a type of its own, so that a caller can treat "there is no such
 * secret" in another way than "OpenBao is down". The reasons never hold a token, a secret or the body of an answer.
 */
public sealed interface Answer<T> {

    /** OpenBao gave what was asked for. */
    record Found<T>(T value) implements Answer<T> {
    }

    /** There is no such secret, or its newest version is deleted. */
    record Missing<T>() implements Answer<T> {
    }

    /** OpenBao does not accept the token, or the token may not read this. */
    record Refused<T>(String reason) implements Answer<T> {
    }

    /** OpenBao gave no answer in time, or says that it cannot serve now, for example because it is sealed. */
    record Unavailable<T>(String reason) implements Answer<T> {
    }

    /** There was an answer, but not one this library understands. Asking again will not help. */
    record Unreadable<T>(String reason) implements Answer<T> {
    }
}
