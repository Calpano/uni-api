package com.calpano.uniapi.io;

/**
 * How {@link OpenApiImporter} treats a document. By default it takes the document as it is, and an
 * error in it fails the import; each option is an explicit permission to do otherwise.
 */
public final class ImportOptions {

    /** Take the document as it is. */
    public static final ImportOptions DEFAULT = new ImportOptions(false);

    private final boolean addMissingPathParameters;

    private ImportOptions(boolean addMissingPathParameters) {
        this.addMissingPathParameters = addMissingPathParameters;
    }

    /**
     * Adds a required string path parameter for each path variable that the operation does not
     * declare, as in {@code GET /apps/{app_id}} without an {@code app_id} parameter. Such a document
     * is wrong, but published specs have it, and a schema validator cannot see it.
     */
    public static ImportOptions addMissingPathParameters() {
        return new ImportOptions(true);
    }

    public boolean addsMissingPathParameters() {
        return addMissingPathParameters;
    }
}
