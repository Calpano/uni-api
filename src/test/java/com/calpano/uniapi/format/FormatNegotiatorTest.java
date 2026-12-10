package com.calpano.uniapi.format;

import com.calpano.uniapi.model.Formats;
import com.calpano.uniapi.model.core.ResultFormat;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.google.common.truth.Truth.assertThat;

class FormatNegotiatorTest {

    static final ResultFormat PDF = Formats.produced("application/pdf");
    static final List<ResultFormat> FORMATS = List.of(Formats.JSON, Formats.CSV, Formats.TEXT, PDF);

    private static String pick(String accept) {
        return FormatNegotiator.negotiate(accept, FORMATS).map(ResultFormat::name).orElse("406");
    }

    @Test
    void noOrAnyAcceptGivesTheFirstFormat() {
        assertThat(pick(null)).isEqualTo("json");
        assertThat(pick("")).isEqualTo("json");
        assertThat(pick("*/*")).isEqualTo("json");
        assertThat(pick("*")).isEqualTo("json");
    }

    @Test
    void exactMatch() {
        assertThat(pick("text/csv")).isEqualTo("csv");
        assertThat(pick("application/pdf")).isEqualTo("pdf");
        assertThat(pick("TEXT/CSV; charset=utf-8")).isEqualTo("csv");
    }

    @Test
    void highestQualityWins() {
        assertThat(pick("application/json;q=0.5, text/csv")).isEqualTo("csv");
        assertThat(pick("text/csv;q=0.2, application/pdf;q=0.9")).isEqualTo("pdf");
    }

    @Test
    void tiesGoToTheApisOwnOrder() {
        assertThat(pick("text/*")).isEqualTo("csv");   // csv is declared before text
        assertThat(pick("text/plain, text/csv")).isEqualTo("csv");
    }

    @Test
    void theMostSpecificRangeDecidesItsFormat() {
        // */* allows everything, but text/csv;q=0 rules CSV out and text/* lowers TEXT
        assertThat(pick("text/csv;q=0, text/*;q=0.3, */*;q=0.1")).isEqualTo("text");
        assertThat(pick("application/json;q=0, */*")).isEqualTo("csv");
    }

    @Test
    void nothingAcceptableIs406() {
        assertThat(pick("image/png")).isEqualTo("406");
        assertThat(pick("application/json;q=0")).isEqualTo("406");
    }

    @Test
    void unparseableEntriesAreSkipped() {
        assertThat(pick("garbage, text/csv")).isEqualTo("csv");
        assertThat(pick("garbage")).isEqualTo("json");   // nothing parseable: as if absent
        assertThat(pick("text/csv;q=abc, application/json")).isEqualTo("json");
    }

    @Test
    void byName() {
        assertThat(FormatNegotiator.byName("CSV", FORMATS)).hasValue(Formats.CSV);
        assertThat(FormatNegotiator.byName("xml", FORMATS)).isEmpty();
    }
}
