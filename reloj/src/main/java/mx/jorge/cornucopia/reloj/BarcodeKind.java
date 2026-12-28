package mx.jorge.cornucopia.reloj;

public enum BarcodeKind {
    EAN13("EAN-13"),
    EAN8("EAN-8"),
    UPCA("UPC-A"),
    UPCE("UPC-E"),
    CODE128("CODE 128");

    public final String label;

    BarcodeKind(String label) {
        this.label = label;
    }
}
