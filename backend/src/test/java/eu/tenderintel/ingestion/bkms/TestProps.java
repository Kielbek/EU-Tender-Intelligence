package eu.tenderintel.ingestion.bkms;

import eu.tenderintel.config.AppProperties;
import org.mockito.Mockito;

final class TestProps {

    private TestProps() {
    }

    static AppProperties props() {
        AppProperties props = Mockito.mock(AppProperties.class);
        Mockito.when(props.bkms()).thenReturn(new AppProperties.Bkms("http://127.0.0.1:9/disabled", 0, 31, false,
                java.time.Duration.ZERO));
        return props;
    }
}
