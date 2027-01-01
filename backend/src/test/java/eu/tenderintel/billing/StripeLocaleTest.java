package eu.tenderintel.billing;

import static org.assertj.core.api.Assertions.assertThat;

import com.stripe.param.checkout.SessionCreateParams.Locale;
import org.junit.jupiter.api.Test;

class StripeLocaleTest {

    @Test
    void mapsInterfaceLanguagesToStripeLocales() {
        assertThat(StripeSdkGateway.stripeLocale(Locale.class, "de", Locale.EN)).isEqualTo(Locale.DE);
        assertThat(StripeSdkGateway.stripeLocale(Locale.class, "mt", Locale.EN)).isEqualTo(Locale.MT);
        assertThat(StripeSdkGateway.stripeLocale(Locale.class, "ga", Locale.EN)).isEqualTo(Locale.EN);
        assertThat(StripeSdkGateway.stripeLocale(Locale.class, "auto", Locale.EN)).isEqualTo(Locale.EN);
        assertThat(StripeSdkGateway.stripeLocale(Locale.class, null, Locale.EN)).isEqualTo(Locale.EN);
    }
}
