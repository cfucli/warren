package cfucli.warren.wormhole;

import datapotter.datahelper.Data;

@Data
public final class Progress extends Progress_A {
    Stage stage;
    String code;
    Long done;
    Long total;
    String detail;
}
