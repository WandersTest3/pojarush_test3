package sun.net.dns;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Java 8 reads the DNS servers from /etc/resolv.conf, which Android doesn't have: the addresses a
 * server's name stands for (`_minecraft._tcp`) were never found. The later Javas are told by
 * `ext.net.resolvPath`. */
public class ResolverConfigurationImpl extends ResolverConfiguration {
    private static final class OptionsImpl extends Options {}

    private final Options options = new OptionsImpl();

    @Override
    public List<String> searchlist() {
        return Collections.emptyList();
    }

    @Override
    public List<String> nameservers() {
        return Arrays.asList(System.getProperty("pojarush.dns", "1.1.1.1,8.8.8.8").split(","));
    }

    @Override
    public Options options() {
        return options;
    }
}
