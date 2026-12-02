package ponto.tools.shared.adapter.out.keychain;

import ponto.tools.shared.application.port.out.SecretStorePort;

/**
 * Windows adapter.
 *
 * <p>Reading back a credential requires Credential Manager ({@code CredReadW}),
 * which {@code cmdkey} cannot do; writing via JNA P/Invoke is doable but was
 * not verified against a live Windows machine — shipping untested P/Invoke
 * against a system component is riskier than an honest gap. Until verified on
 * Windows, the adapter is a documented unsupported fallback so the UI degrades
 * cleanly (variables marked secret can't be stored) instead of failing
 * mysteriously.
 *
 * <p>To enable it, implement {@link SecretStorePort} here with JNA
 * ({@code CredReadW}/{@code CredWriteW}/{@code CredDeleteW} from
 * {@code advapi32.dll}) and return an instance from {@link #create()}.
 */
public final class KeychainWindows implements SecretStorePort {

    /** Always null — see class note. */
    static SecretStorePort create() {
        return null;
    }

    private KeychainWindows() { }

    public boolean available() { return false; }
    public String get(String service, String account) { return null; }
    public void put(String service, String account, String secret) {
        throw new IllegalStateException("Windows Credential Manager ainda não implementado (veja KeychainWindows).");
    }
    public void delete(String service, String account) {
        throw new IllegalStateException("Windows Credential Manager ainda não implementado (veja KeychainWindows).");
    }
}
