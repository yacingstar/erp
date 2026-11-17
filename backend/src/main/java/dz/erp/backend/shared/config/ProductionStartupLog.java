package dz.erp.backend.shared.config;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Profile "prod": one log line when the application is ready (where it is published). Never logs a secret. */
@Component
@Profile("prod")
class ProductionStartupLog {

	private static final Log logger = LogFactory.getLog(ProductionStartupLog.class);

	private final String publicBaseUrl;

	ProductionStartupLog(@Value("${erp.public-base-url}") String publicBaseUrl) {
		this.publicBaseUrl = publicBaseUrl;
	}

	@EventListener(ApplicationReadyEvent.class)
	void ready() {
		logger.info("ERP ready (profile prod), public address " + publicBaseUrl);
	}

}
