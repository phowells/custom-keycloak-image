package com.paulhowells.keycloak.granttype.privacyzoneexchange;

import org.jboss.logging.Logger;
import org.keycloak.Config;
import org.keycloak.protocol.oidc.grants.OAuth2GrantType;
import org.keycloak.protocol.oidc.grants.OAuth2GrantTypeFactory;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.provider.ProviderConfigProperty;

import java.util.Collections;
import java.util.List;

public class PrivacyZoneExchangeGrantTypeFactory implements OAuth2GrantTypeFactory {

    private static final Logger logger = Logger.getLogger(PrivacyZoneExchangeGrantTypeFactory.class);

    public static final String PROVIDER_ID = "urn:citz:params:oauth:grant-type:privacy-zone-token-exchange";

    @Override
    public OAuth2GrantType create(KeycloakSession session) {
        logger.debug("<create");
        OAuth2GrantType result = new PrivacyZoneExchangeGrantType(session);
        logger.debug(">create "+result);
        return result;
    }

    @Override
    public void init(Config.Scope config) {

    }

    @Override
    public void postInit(KeycloakSessionFactory factory) {

    }

    @Override
    public void close() {

    }

    @Override
    public String getId() {
        return PROVIDER_ID;
    }

    @Override
    public List<ProviderConfigProperty> getConfigMetadata() {
        return Collections.emptyList();
    }

    @Override
    public String getShortcut() {
        return "pzx";
    }
}
