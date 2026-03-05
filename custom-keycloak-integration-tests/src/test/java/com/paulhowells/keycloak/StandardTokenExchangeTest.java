package com.paulhowells.keycloak;

import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.admin.client.KeycloakBuilder;
import org.keycloak.representations.AccessTokenResponse;
import org.keycloak.representations.idm.CredentialRepresentation;
import org.keycloak.representations.idm.UserRepresentation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.ws.rs.client.ClientBuilder;
import jakarta.ws.rs.core.Form;

import jakarta.ws.rs.client.Client;
import jakarta.ws.rs.client.Entity;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Collections;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeAll;

import java.util.Base64;

public class StandardTokenExchangeTest extends BaseKeycloakTest {

    private static final Logger logger = LoggerFactory.getLogger(StandardTokenExchangeTest.class);

    // These should match what your KeycloakConfigurer creates in the test realm
    private static final String REALM = "app-realm-tex"; // ← adjust if your realm name is different

    // Client that starts with a user login (confidential or public)
    private static final String UI_ZONE_1_CLIENT_ID = "app-ui-zone-1";
    private static final String UI_ZONE_1_CLIENT_SECRET = "password"; 
    private static final String API_ZONE_1_CLIENT_ID = "app-api-zone-1";
    private static final String API_ZONE_1_CLIENT_SECRET = "password"; 
    private static final String API_ZONE_1_SDX_CLIENT_ID = "app-api-zone-1-sdx";
    private static final String API_ZONE_1_SDX_CLIENT_SECRET = "password"; 
    private static final String API_ZONE_2_CLIENT_ID = "app-api-zone-2";
    private static final String API_ZONE_3_CLIENT_SECRET = "password"; 

    // A test user that exists in your realm (created by your configurer)
    private static final String TEST_USERNAME = "testuser";
    private static final String TEST_PASSWORD = "password";

    @BeforeAll
    static void beforeAllTest() {
        try (Keycloak keycloak = KeycloakBuilder.builder()
            .serverUrl(container.getUrl())
            .realm("master")
            .clientId("admin-cli")          
            .username(KEYCLOAK_ADMIN_USERNAME)
            .password(KEYCLOAK_ADMIN_PASSWORD)
            .grantType("password")
            .build()) {

            // Build the new user
            UserRepresentation newUser = new UserRepresentation();
            newUser.setUsername(TEST_USERNAME);
            newUser.setEnabled(true);
            newUser.setEmail("some@email.com");

            // Set password (permanent)
            CredentialRepresentation cred = new CredentialRepresentation();
            cred.setTemporary(false);
            cred.setType(CredentialRepresentation.PASSWORD);
            cred.setValue(TEST_PASSWORD);
            newUser.setCredentials(Collections.singletonList(cred));

            // Create the user **in the target realm**
            Response response = keycloak.realm(REALM).users().create(newUser);

            assertEquals(201, response.getStatus());

            response.close();
        }
    }

    @Test
    void testTokenExchangeFlow() {
        // Step 1: Get an initial access token as the requesting client (user login)
        try (Keycloak keycloak = KeycloakBuilder.builder()
            .serverUrl(container.getUrl())
            .realm(REALM)
            .clientId(UI_ZONE_1_CLIENT_ID)
            .clientSecret(UI_ZONE_1_CLIENT_SECRET)
            .username(TEST_USERNAME)
            .password(TEST_PASSWORD)
            .grantType("password")
            .scope("openid basic app-api-zone-1-aud")
            .build()) {

            AccessTokenResponse initialToken = keycloak.tokenManager().getAccessToken();
            logger.info("Initial access token obtained for user: {}", TEST_USERNAME);
            assertNotNull(initialToken.getToken());
            assertNotNull(initialToken.getRefreshToken());

            logger.info("\nInitial Token Claims:\n{}", decodeJwtPayload(initialToken.getToken()));

            AccessTokenResponse exchangedToken = performTokenExchange(
                API_ZONE_1_CLIENT_ID, 
                API_ZONE_1_CLIENT_SECRET, 
                initialToken.getToken(), 
                API_ZONE_2_CLIENT_ID
            );

            logger.info("\nExchanged Token Claims:\n{}", decodeJwtPayload(exchangedToken.getToken()));

            // // Step 2: Perform token exchange
            // AccessTokenResponse exchangedToken = performTokenExchange(initialToken.getToken());

            // logger.info("Token exchange successful - new token issued for audience: {}", AUDIENCE_CLIENT_ID);
            // assertNotNull(exchangedToken.getToken());
            // assertTrue(exchangedToken.getToken().length() > 0);

            // logger.info("\nExchanged Token Claims:\n{}", decodeJwtPayload(exchangedToken.getToken()));

            // // ← Only this line added
            // compareTokenClaims(initialToken.getToken(), exchangedToken.getToken());
        }
    }

    private void compareTokenClaims(String initialTokenStr, String exchangedTokenStr) {
        try {
            ObjectMapper mapper = new ObjectMapper();

            // Decode initial token payload
            Map<String, Object> initialClaims = decodeJwtPayload(initialTokenStr, mapper);
            // Decode exchanged token payload
            Map<String, Object> exchangedClaims = decodeJwtPayload(exchangedTokenStr, mapper);

            Set<String> ignored = Set.of("sub", "jti");

            // Compare all claims from initial token (except ignored)
            initialClaims.forEach((claim, value) -> {
                if (!ignored.contains(claim)) {
                    Object exchangedValue = exchangedClaims.get(claim);
                    assertEquals(value, exchangedValue,
                        "Claim '" + claim + "' differs between initial and exchanged token");
                }
            });

            // Check no unexpected extra claims in exchanged token
            exchangedClaims.keySet().forEach(claim -> {
                if (!initialClaims.containsKey(claim) && !ignored.contains(claim)) {
                    fail("Exchanged token has unexpected extra claim: " + claim);
                }
            });

            // Log the expected differences
            logger.info("sub changed: {} → {}", initialClaims.get("sub"), exchangedClaims.get("sub"));
            logger.info("jti changed: {} → {}", initialClaims.get("jti"), exchangedClaims.get("jti"));

        } catch (Exception e) {
            fail("Failed to compare token claims", e);
        }
    }

    private Map<String, Object> decodeJwtPayload(String tokenStr, ObjectMapper mapper) throws Exception {
        String[] parts = tokenStr.split("\\.");
        if (parts.length < 2) {
            throw new IllegalArgumentException("Invalid JWT format");
        }

        // Decode payload (part 1 = header, part 2 = payload)
        String payloadBase64 = parts[1];
        byte[] decodedBytes = java.util.Base64.getUrlDecoder().decode(payloadBase64);
        String payloadJson = new String(decodedBytes);

        // Optional: log raw payload for debugging
        logger.debug("Decoded JWT payload: {}", payloadJson);

        // Parse JSON to Map
        return mapper.readValue(payloadJson, Map.class);
    }

    private AccessTokenResponse performTokenExchange(String clientId, String clientSecret, String subjectToken, String audience) {
        Form form = new Form()
                .param("grant_type", "urn:ietf:params:oauth:grant-type:token-exchange")
                .param("client_id", clientId)
                .param("client_secret", clientSecret)
                .param("subject_token", subjectToken)
                .param("subject_token_type", "urn:ietf:params:oauth:token-type:access_token")
                .param("audience", audience);

        String tokenUrl = container.getUrl() + "/realms/" + REALM + "/protocol/openid-connect/token";

        try (Client client = ClientBuilder.newClient()) {
            Response response = client.target(tokenUrl)
                    .request(MediaType.APPLICATION_JSON_TYPE)
                    .post(Entity.form(form));

            if (response.getStatus() != 200) {
                String errorBody = response.readEntity(String.class);
                logger.error("Token exchange failed: {} - {}", response.getStatus(), errorBody);
                fail("Token exchange HTTP error: " + response.getStatus() + " - " + errorBody);
            }

            return response.readEntity(AccessTokenResponse.class);
        }
    }

    // private AccessTokenResponse performTokenExchange(String subjectToken) {
    //     Form form = new Form()
    //             .param("grant_type", "urn:citz:params:oauth:grant-type:privacy-zone-token-exchange")
    //             .param("client_id", EXCHANGER_CLIENT_ID)
    //             .param("client_secret", EXCHANGER_CLIENT_SECRET)
    //             .param("subject_token", subjectToken)
    //             .param("subject_token_type", "urn:ietf:params:oauth:token-type:access_token");

    //     String tokenUrl = container.getUrl() + "/realms/" + REALM + "/protocol/openid-connect/token";

    //     try (Client client = ClientBuilder.newClient()) {
    //         Response response = client.target(tokenUrl)
    //                 .request(MediaType.APPLICATION_JSON_TYPE)
    //                 .post(Entity.form(form));

    //         if (response.getStatus() != 200) {
    //             String errorBody = response.readEntity(String.class);
    //             logger.error("Token exchange failed: {} - {}", response.getStatus(), errorBody);
    //             fail("Token exchange HTTP error: " + response.getStatus() + " - " + errorBody);
    //         }

    //         return response.readEntity(AccessTokenResponse.class);
    //     }
    // }
    
    public static String decodeJwtPayload(String jwt) {
        try {
            String[] parts = jwt.split("\\.");
            if (parts.length < 2) {
                return "Invalid JWT";
            }
            String payload = parts[1];

            // Add missing padding
            int paddingNeeded = (4 - payload.length() % 4) % 4;
            payload += "=".repeat(paddingNeeded);

            byte[] decoded = Base64.getUrlDecoder().decode(payload);
            String json = new String(decoded, java.nio.charset.StandardCharsets.UTF_8);

            // Optional: pretty-print with simple string formatting (no deps)
            // or paste into an online JSON prettifier for now
            return json.replace(",", ",\n").replace("{", "{\n").replace("}", "\n}");
        } catch (Exception e) {
            return "Decode failed: " + e.getMessage();
        }
    }
}