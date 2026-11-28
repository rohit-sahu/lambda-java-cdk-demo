package com.example.lambdademo;

import java.net.URI;
import software.amazon.awscdk.App;

record AuthConfig(String mode, String issuer, String audience, String scope) {
    static AuthConfig fromContext(App app) {
        Object rawMode = app.getNode().tryGetContext("authMode");
        if ("new".equals(rawMode)) {
            return new AuthConfig("new", null, null, null);
        }
        if ("none".equals(rawMode)) {
            return new AuthConfig("none", null, null, null);
        }
        if (!"existing".equals(rawMode)) {
            throw new IllegalArgumentException("Set -c authMode=new, -c authMode=existing, or -c authMode=none");
        }
        String issuer = required(app, "authIssuer");
        String audience = required(app, "authAudience");
        String scope = required(app, "authScope");
        URI uri = URI.create(issuer);
        if (!"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                || uri.getQuery() != null || uri.getFragment() != null || uri.getPort() != -1) {
            throw new IllegalArgumentException("authIssuer must be an HTTPS issuer URL without credentials, port, query or fragment");
        }
        if (!scope.matches("\\S+/\\S+") || audience.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("authScope must be a single resource-server/scope and authAudience a single client ID");
        }
        return new AuthConfig("existing", issuer, audience, scope);
    }

    private static String required(App app, String key) {
        Object value = app.getNode().tryGetContext(key);
        if (!(value instanceof String text) || text.isBlank() || !text.equals(text.trim())) {
            throw new IllegalArgumentException("Set -c " + key + " for existing Cognito configuration");
        }
        return text;
    }
}
