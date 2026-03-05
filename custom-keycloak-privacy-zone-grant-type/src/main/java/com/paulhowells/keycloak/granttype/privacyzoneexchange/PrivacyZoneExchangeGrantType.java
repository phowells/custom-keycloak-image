package com.paulhowells.keycloak.granttype.privacyzoneexchange;

import org.keycloak.events.Details;
import org.keycloak.events.Errors;
import org.keycloak.events.EventBuilder;
import org.keycloak.events.EventType;
import org.keycloak.models.KeycloakContext;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.protocol.oidc.grants.OAuth2GrantType;
import org.keycloak.representations.AccessToken;
import org.keycloak.representations.AccessTokenResponse;
import org.jboss.logging.Logger;
import org.keycloak.OAuthErrorException;
import org.keycloak.common.ClientConnection;
import org.keycloak.services.CorsErrorResponseException;
import org.keycloak.services.ErrorResponseException;
import org.keycloak.services.cors.Cors;
import org.keycloak.services.managers.AuthenticationManager;
import jakarta.ws.rs.core.MultivaluedMap;
import jakarta.ws.rs.core.Response;
import java.util.UUID;

public class PrivacyZoneExchangeGrantType implements OAuth2GrantType {

    private static final Logger logger = Logger.getLogger(PrivacyZoneExchangeGrantType.class);

    private final KeycloakSession session;

    public PrivacyZoneExchangeGrantType(KeycloakSession session) {
        logger.debug("<PrivacyZoneExchangeGrantType");
        this.session = session;
        logger.debug(">PrivacyZoneExchangeGrantType");
    }

    @Override
    public EventType getEventType() {
        return EventType.TOKEN_EXCHANGE;
    }

    @Override
    public Response process(OAuth2GrantType.Context context) {
        logger.debug("<process");
        
        EventBuilder event = context.getEvent();
        Cors cors = context.getCors();
        ClientConnection clientConnection = context.getClientConnection();
        
        // Access form params via KeycloakContext
        KeycloakContext kcContext = session.getContext();
        MultivaluedMap<String, String> formParams = kcContext.getHttpRequest().getDecodedFormParameters();

        String subjectTokenStr = formParams.getFirst("subject_token");
        if (subjectTokenStr == null || subjectTokenStr.trim().isEmpty()) {
            event.detail(Details.REASON, "subject_token is required");
            event.error(Errors.INVALID_TOKEN);
            throw new ErrorResponseException(
                "invalid_request",
                "subject_token is required",
                Response.Status.BAD_REQUEST
            );
        }

        logger.debugf("Received subject_token JWT (raw): %s", subjectTokenStr);

        try {
            String[] parts = subjectTokenStr.split("\\.");
            if (parts.length >= 2) {
                String header = new String(java.util.Base64.getUrlDecoder().decode(parts[0]));
                String payload = new String(java.util.Base64.getUrlDecoder().decode(parts[1]));
                logger.debugf("Subject token header: %s", header);
                logger.debugf("Subject token payload: %s", payload);
            }
        } catch (Exception e) {
            logger.debug("Failed to decode subject_token for logging", e);
        }

        RealmModel realm = context.getRealm();

        // Verify & parse the subject token
        AccessToken original;

            AuthenticationManager.AuthResult authResult = AuthenticationManager.
            verifyIdentityToken(
                session, 
                realm, 
                session.getContext().getUri(), 
                clientConnection, 
                true, 
                true, 
                null,
                false, 
                subjectTokenStr, 
                context.getHeaders(), 
                verifier -> {}
            );
            if (authResult == null) {
                event.detail(Details.REASON, "subject_token validation failure");
                event.error(Errors.INVALID_TOKEN);
                throw new CorsErrorResponseException(cors, OAuthErrorException.INVALID_REQUEST, "Invalid token", Response.Status.BAD_REQUEST);
            }

            original = authResult.token();

        // Extract required values for privacy zone translation

        // ───────────────────────────────────────────────
        // Reject if original token has no audience
        // ───────────────────────────────────────────────
        String[] audiences = original.getAudience();
        if (audiences == null || audiences.length == 0) {
            throw new ErrorResponseException(
                "invalid_grant",
                "subject_token must have at least one audience (aud claim)",
                Response.Status.BAD_REQUEST
            );
        }

        // ───────────────────────────────────────────────
        // Reject if original token has no AuthorizedParty
        // ───────────────────────────────────────────────
        String authorizedParty = original.getIssuedFor();
        if (authorizedParty == null || authorizedParty.isBlank()) {
            throw new ErrorResponseException(
                "invalid_grant",
                "subject_token must have an authorized party (azp claim)",
                Response.Status.BAD_REQUEST
            );
        }

        String originalSub = original.getSubject();
        if (originalSub == null || originalSub.isBlank()) {
            throw new ErrorResponseException(
                "invalid_grant",
                "subject_token must have a subject (sub claim)",
                Response.Status.BAD_REQUEST
            );
        }

        // Compute new subject (your privacy-zone logic)
        String newSub = computePrivacyZoneSub(authorizedParty, originalSub, audiences);

        // Build new token - copy everything exactly except sub and jti

        AccessToken newToken = (AccessToken)new AccessToken()
                .issuer(original.getIssuer())
                .type("Bearer")
                .id(UUID.randomUUID().toString())           // new jti
                .iat(original.getIat())
                .exp(original.getExp())
                .iat(original.getIat())
                .audience(original.getAudience())
                .issuedFor(authorizedParty)
                .subject(newSub);

        newToken.setSessionId(original.getSessionId());
        newToken.setScope(original.getScope());

        // Exact copy of all other/custom claims
        newToken.getOtherClaims().putAll(original.getOtherClaims());

        // Sign the token
        String encodedToken = session.tokens().encode(newToken);

        // Build response (access token only, no refresh)
        AccessTokenResponse tokenResponse = new AccessTokenResponse();
        tokenResponse.setToken(encodedToken);
        tokenResponse.setTokenType("Bearer");
        tokenResponse.setExpiresIn(original.getExp() - original.getIat());
        tokenResponse.setScope(original.getScope());

        logger.debug(">process");
        return Response.ok(tokenResponse).build();
    }

    /**
     * Computes the privacy-zone-specific subject for the target audience/zone.
     *
     * This method is expected to make an external call (database, service, cache, etc.)
     * to translate the original subject into a privacy-zone specific identifier.
     *
     * @param authorizedParty  the client that originally requested the token (azp)
     * @param originalSub       the original subject (user ID)
     * @param audiences         the audiences from the original token (guaranteed non-empty)
     * @return the new subject identifier to use in the privacy zone
     */
    private String computePrivacyZoneSub(String authorizedParty, String originalSub, String[] audiences) {
        if (originalSub == null) {
            return null;
        }

        // Your real implementation here (database call, service call, etc.)
        //
        // Example placeholder:
        String primaryAudience = audiences[0];
        return "pz-" + primaryAudience + "-" + originalSub;

        // Real-world example structure:
        //
        // We should be able to determine the current privacy zone based on the authorizedParty but there could also
        // be a separate claim to indicate original privacy Zone.
        //
        // We will have to have some logic to handle multiple audiences.
        // Ideally a cross domain request will only have a single audience so maybe we should just reject it outright
        // when there are multiple.  We could also confirm that all of the audiences map to the same target privacy zone.
        //
        // return privacyZoneService.translateSubject(
        //     authorizedParty,
        //     originalSub,
        //     primaryAudience
        // );
    }

    @Override
    public void close() {
        // No-op (required by Provider interface)
    }
}