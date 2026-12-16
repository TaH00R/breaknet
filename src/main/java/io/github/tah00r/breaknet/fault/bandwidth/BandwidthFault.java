package io.github.tah00r.breaknet.fault.bandwidth;

import io.github.tah00r.breaknet.fault.FaultConfig;

import java.io.InputStream;

public final class BandwidthFault {

    private BandwidthFault() {
    }

    public static InputStream wrapUpload(
            FaultConfig config,
            InputStream input
    ) {
        return wrap(
                input,
                config.enabled()
                        ? config.uploadBytesPerSecond()
                        : 0
        );
    }

    public static InputStream wrapDownload(
            FaultConfig config,
            InputStream input
    ) {
        return wrap(
                input,
                config.enabled()
                        ? config.downloadBytesPerSecond()
                        : 0
        );
    }

    private static InputStream wrap(
            InputStream input,
            long limit
    ) {
        if (limit == 0) {
            return input;
        }

        return new ThrottledInputStream(input, limit);
    }
}