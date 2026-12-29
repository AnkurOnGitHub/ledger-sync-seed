package in.simplifymoney.ledgersync;

import static org.junit.jupiter.api.Assertions.assertEquals;

import in.simplifymoney.ledgersync.ingest.IngestService;
import in.simplifymoney.ledgersync.model.NormalizedTxn;
import in.simplifymoney.ledgersync.parse.Parsers;
import in.simplifymoney.ledgersync.store.SqlLedgerStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Uses the real SQL store, because that is where repeats used to pile up. */
class RerunTest {

    private static final Path CORPUS = Path.of("fixtures", "corpus-a.jsonl");

    private static SqlLedgerStore newStore() throws Exception {
        SqlLedgerStore store = new SqlLedgerStore(
                Files.createTempDirectory("ledger-test").resolve("ledger"));
        store.migrate(Path.of("db", "migration"));
        return store;
    }

    @Test
    void theSameCorpusTwiceChangesNothing() throws Exception {
        try (SqlLedgerStore store = newStore()) {
            IngestService ingest = new IngestService(new Parsers(), store);
            ingest.ingestFile(CORPUS);
            List<NormalizedTxn> first = store.built();
            long rows = store.count();

            ingest.ingestFile(CORPUS);

            assertEquals(first, store.built());
            assertEquals(rows, store.count());
        }
    }

    @Test
    void overlappingPartsGiveTheSameLedgerAsTheWholeFile() throws Exception {
        List<String> lines = Files.readAllLines(CORPUS);
        Path dir = Files.createTempDirectory("ledger-parts");
        Path later = Files.write(dir.resolve("later.jsonl"), lines.subList(200, lines.size()));
        Path earlier = Files.write(dir.resolve("earlier.jsonl"), lines.subList(0, 300));

        try (SqlLedgerStore whole = newStore(); SqlLedgerStore parts = newStore()) {
            new IngestService(new Parsers(), whole).ingestFile(CORPUS);
            new IngestService(new Parsers(), parts).ingestFile(later);
            new IngestService(new Parsers(), parts).ingestFile(earlier);
            assertEquals(whole.built(), parts.built());
        }
    }
}
