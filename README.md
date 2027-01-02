# massif

The shared foundation of the products suone (networks) and mazot (servers and IT services): what they have in common and
what needs no product knowledge. suone was called `netctl` and mazot `infractl`; this repository was called `platform`
until December 2026. It holds four things, released together with one version:

- **`consensus`**, a Java library: the Raft wiring (Apache Ratis), the mTLS material, and the table that records the last
  applied log index.
- **`openbao`**, a Java library: reading secrets and their metadata from OpenBao. It does not need `consensus`.
- **`login`**, a Java library: signing in with Keycloak, and who makes a request. It needs neither of the two.
- **[`massif-estate`](src/python/estate/README.md)**, a Python package: the commands with which an operator's repository
  makes a site's machine, its secrets, and deploys the product there.

## What belongs here

- **Here:** infrastructure that any product can use without a change. Where it needs something of the product, the
  product supplies it as a bean or a setting. massif never depends on a product.
- **In the product:** its data model, its events, and everything that knows its domain.
- **Generated, not here:** what cleon-firn generates from a product's model, such as mappings, DTOs and endpoints.

## Delivery

A product's delivery (build, test, release, deploy) is not here. That is
[simplon](https://github.com/marcozwyssig/simplon). `massif-estate` only prepares what simplon needs at a site, and calls
simplon.

## Use the Java library

The libraries are in this repository's Maven registry on GitHub Packages:

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        mavenCentral()
        maven("https://maven.pkg.github.com/marcozwyssig/massif") {
            credentials {
                username = "token"
                password = System.getenv("GITHUB_TOKEN")
            }
            content { includeGroup("info.zwyssig.massif") }
        }
    }
}

// build.gradle.kts
implementation("info.zwyssig.massif:consensus:<version>")
implementation("info.zwyssig.massif:openbao:<version>")
implementation("info.zwyssig.massif:login:<version>")
```

The releases are the [tags](https://github.com/marcozwyssig/massif/tags) of this repository, without the `v`.

GitHub asks every reader for a token with `read:packages`, although this repository is public.

For `consensus`, the product's Liquibase master includes the applied-index table:
`<include file="db/changelog/massif-raft-applied-index.xml"/>`.

### Secrets from OpenBao

The product reads the address and the token from its own configuration and hands them over as a bean. Without that bean
nothing connects.

```java
@Bean
OpenBaoSettings openBaoSettings(ProductProperties own) {
    return new OpenBaoSettings(own.address(), own.token(), Duration.ofSeconds(5));
}
```

It then gets an `OpenBao` bean. Every outcome has its own type, so "no such secret" is never mistaken for "OpenBao is
down":

```java
switch (openBao.read(new SecretLocation("secret", "app/db"))) {
    case Answer.Found<Secret>(Secret secret) -> use(secret.field("password"));
    case Answer.Missing<Secret> missing -> ...
    case Answer.Refused<Secret>(String reason) -> ...
    case Answer.Unavailable<Secret>(String reason) -> ...
    case Answer.Unreadable<Secret>(String reason) -> ...
}
```

At the start the token is checked and the outcome logged; a bad outcome does not stop the application. A product with
several tokens declares one `OpenBao` bean for each. `new OpenBao(settings)` also works without Spring.

A token runs out unless it is renewed. massif does that in the background for the tokens the product names; the name is
for the log:

```java
@Bean
TokenRenewalSettings tokenRenewal(OpenBao openBao) {
    return new TokenRenewalSettings(List.of(new NamedToken("app", openBao)));
}
```

Every 6 hours it looks at each token and renews it once 0.66 of its period has passed. A second constructor takes other
values.

`new OpenBaoStatusProbe(openBao, "pki").probe()` tells how OpenBao is right now: reachable, sealed, token accepted and for
how long, and the certificate of the authority mounted at `pki`. It never throws. Leave the mount out if the product
issues no certificates.

A database password is needed before Spring makes any bean. For that the product extends `EarlySecretLoader`, reads its own
property names there and registers the class in `META-INF/spring.factories`:

```java
class DatabasePassword extends EarlySecretLoader {
    DatabasePassword(DeferredLogFactory logs) { super(logs); }

    @Override
    protected Optional<EarlySecret> secret(ConfigurableEnvironment env) {
        if (!env.getProperty("app.vault.enabled", Boolean.class, false)) {
            return Optional.empty();   // nothing changes
        }
        return Optional.of(new EarlySecret("spring.datasource.password", settings(env),
                new SecretLocation("secret", "app/db"), "password"));
    }
}
```

The application then starts with that secret or not at all. It waits up to 15 minutes for OpenBao and the secret; an
unreadable secret ends the start at once.

### Who is signed in

`login` gives the product a `CurrentCaller` bean. Its answer has the same form for a browser session, a token and a client
certificate:

```java
Caller caller = currentCaller.current();   // kind PERSON, MACHINE or NOBODY; name; roles
```

The roles are the realm roles of Keycloak in lower case, without Keycloak's own. A machine has none, and for nobody none
is assumed.

### Signing in with the browser

With `login` in the classpath every path of a web application is closed. The product says where its users are and which
paths are open to everybody:

```java
@Bean
LoginSettings loginSettings(ProductProperties own) {
    var realm = new KeycloakRealm(own.addressForBrowsers(), own.addressForThisApplication());
    return new LoginSettings(realm, own.clientId(), own.clientSecret(), List.of("/actuator/health/**"));
}
```

An application without this bean does not start. One that is meant to run open, such as in development, has a
`WithoutLogin` bean instead, and its log says so at every start.

- A page leads to Keycloak and back. A script's request gets 401 instead.
- The access token is renewed while the person works, and the roles with it: a role taken away in Keycloak is gone here
  after the life of a token. While Keycloak does not answer, people go on working for an hour at most.
- `POST /logout` ends the session here and in Keycloak.
- In Keycloak the client needs the redirect address `<application>/login/oauth2/code/keycloak` and, for the sign-out,
  `<application>/`.
- If the product has Vaadin, Vaadin's own rules are added. Without it nothing of Vaadin is needed.
- Rules of its own for some paths go into a `SecurityFilterChain` bean with a smaller `@Order`.

### Access to an API with a token

```java
@Bean
ApiSettings apiSettings(KeycloakRealm realm) {
    return new ApiSettings(List.of("/api/**"), realm, "product-api");
}
```

On these paths only a token counts, not a session of the browser. Its signature, issuer, times and audience are checked;
in Keycloak an audience mapper puts `product-api` into the tokens that are meant for it. Without a valid token the answer
is 401, without permission 403. The API keeps no session.

It works with and without `LoginSettings`. Without them every path that is not the API is closed.

### Access for machines

A machine proves its name with a client certificate. The server asks for one without insisting
(`server.ssl.client-auth=want`), so a browser still gets in on the same port.

```java
@Bean
MachineSettings machineSettings(OwnNodes nodes) {
    return new MachineSettings(chain -> nodes.know(chain.getFirst()), List.of("/api/nodes/**"));
}
```

The server checks the authority and the dates of a certificate. Whether it is one of the product's machines, the product
decides; if it fails to, the machine stays out. The name is the common name in the certificate. The paths named here are
for machines only, and a person with a valid token gets 403. On the other paths of the API a machine gets in too, but has
no role. A request that brings a token counts as the person of the token, also with a certificate. A
certificate in a browser does not count, so that no other site can make use of it.

### Who tried to sign in

A product that has to answer who signed in and when adds a `SignInListener` bean and stores what it gets:

```java
@Bean
SignInListener signInListener(OwnJournal journal) {
    return attempt -> journal.add(attempt.time(), attempt.way(), attempt.name(), attempt.failure());
}
```

It gets successes and failures, in the browser, with a token and with a certificate, and never the token itself. A session
is reported once. A token and a certificate come with every request and are reported again after an hour at the earliest.
A certificate that the server itself refuses, because of its authority or dates, never reaches the product. An error in
the listener is logged and stops nobody.

### The state of Keycloak

`new KeycloakStatusProbe(realm).probe()` tells whether Keycloak answers, whether it has the realm and whether its keys can
be read. It needs no account and never throws. `problems()` names the setting that does not fit, for example an issuer
that differs from the one Keycloak states, which would refuse every token.

## Work on it

    ./massif.sh test unit          compile and run the JUnit tests, in Docker
    ./massif.sh test estate-unit   run the Python tests; they need sshd, ssh, git and openssl on this machine
    ./massif.sh support layout     show the tree against simplon's directory template

A release is started by hand: the workflow `Release` with a version such as `v0.2.0`, first as a dry run. It asks
for a green CI run of the commit, packs and checks the jars, uploads them and pushes the tag. Then it builds the Python
package from the tag, checks it and uploads it to PyPI, which knows `release.yml` and its environment `pypi` as the
publisher. A published version cannot be replaced; a mistake costs a new version.

## License

MIT, see [LICENSE](LICENSE).
