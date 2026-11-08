package com.taskflow.shared.infrastructure.persistence;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * <b>테스트 전용</b> 인증 기관 — 실행할 때마다 새 키로 만들고 임시 디렉터리에만 둔다(저장소에 인증서·키를 넣지 않는다, P8-T04).
 * 새 의존성 없이 JDK 의 {@code keytool}(테스트 JVM 의 {@code java.home})로 키 쌍·서명을 만들고, MariaDB 가 읽는 PEM 은 JDK
 * {@link KeyStore} API 로 꺼낸다. 키 저장소 비밀번호는 실행마다 무작위이고 비밀이 아니다(임시 파일을 여는 데만 쓴다).
 */
final class TestCertificateAuthority {

    private static final String CA_ALIAS = "ca";
    private static final String SERVER_ALIAS = "server";
    private static final long KEYTOOL_TIMEOUT_SECONDS = 60;

    private final Path directory;
    private final String name;
    private final Path keyStore;
    private final String storePassword = UUID.randomUUID().toString();
    private final Path certificatePem;

    private TestCertificateAuthority(Path directory, String name) {
        this.directory = directory;
        this.name = name;
        this.keyStore = directory.resolve(name + "-ca.p12");
        this.certificatePem = directory.resolve(name + "-ca.pem");
    }

    /** 자체 서명 CA 를 만든다(유효 기간: 하루 전 ~ 이틀 뒤). */
    static TestCertificateAuthority create(Path directory, String name) {
        TestCertificateAuthority authority = new TestCertificateAuthority(directory, name);
        authority.keytool("-genkeypair", "-alias", CA_ALIAS, "-keyalg", "RSA", "-keysize", "2048",
                "-dname", "CN=TaskFlow test-only CA " + name, "-startdate", "-1d", "-validity", "3",
                "-ext", "bc:c=ca:true,pathlen:0", "-ext", "ku:c=keyCertSign,cRLSign",
                "-keystore", authority.keyStore.toString(), "-storetype", "PKCS12", "-storepass", authority.storePassword);
        try {
            authority.writePem(authority.certificatePem, "CERTIFICATE",
                    authority.load(authority.keyStore).getCertificate(CA_ALIAS).getEncoded());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("테스트 CA 인증서를 꺼내지 못했다", e);
        }
        return authority;
    }

    /** 이 CA 의 인증서(PEM) — 클라이언트가 믿을 인증서({@code serverSslCert}). */
    Path certificatePem() {
        return certificatePem;
    }

    /**
     * 이 CA 가 서명한 서버 인증서와 그 개인 키(PEM, PKCS#8). 인증서 주체 이름(CN)은 호스트가 아니므로 이름 검사는 SAN 만 본다.
     *
     * @param host SAN 에 넣을 이름 하나 — IP 리터럴이면 {@code IP:}, 아니면 {@code DNS:}
     */
    ServerCertificate issueServerCertificate(String host) {
        Path serverStore = directory.resolve(name + "-server.p12");
        Path request = directory.resolve(name + "-server.csr");
        Path certificate = directory.resolve(name + "-server-cert.pem");
        Path key = directory.resolve(name + "-server-key.pem");
        keytool("-genkeypair", "-alias", SERVER_ALIAS, "-keyalg", "RSA", "-keysize", "2048",
                "-dname", "CN=TaskFlow test-only database server", "-validity", "3",
                "-keystore", serverStore.toString(), "-storetype", "PKCS12", "-storepass", storePassword);
        keytool("-certreq", "-alias", SERVER_ALIAS, "-keystore", serverStore.toString(), "-storepass", storePassword,
                "-file", request.toString());
        keytool("-gencert", "-alias", CA_ALIAS, "-keystore", keyStore.toString(), "-storepass", storePassword,
                "-infile", request.toString(), "-outfile", certificate.toString(), "-rfc",
                "-startdate", "-1d", "-validity", "3",
                "-ext", "san=" + (isIpLiteral(host) ? "ip:" : "dns:") + host,
                "-ext", "ku:c=digitalSignature,keyEncipherment", "-ext", "eku=serverAuth");
        try {
            Key privateKey = load(serverStore).getKey(SERVER_ALIAS, storePassword.toCharArray());
            writePem(key, "PRIVATE KEY", privateKey.getEncoded());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("테스트 서버 키를 꺼내지 못했다", e);
        }
        return new ServerCertificate(certificate, key);
    }

    record ServerCertificate(Path certificatePem, Path privateKeyPem) {
    }

    static boolean isIpLiteral(String host) {
        return host.matches("[0-9.]+") || host.contains(":");
    }

    /** 이름이 가리키는 IPv4 주소(리터럴) — 같은 서버에 "인증서에 없는 이름"으로 닿는 데 쓴다. */
    static String ipv4LiteralOf(String host) {
        try {
            for (InetAddress address : InetAddress.getAllByName(host)) {
                if (address instanceof java.net.Inet4Address) {
                    return address.getHostAddress();
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        throw new IllegalStateException("IPv4 주소가 없는 호스트: " + host);
    }

    private KeyStore load(Path store) {
        try (InputStream in = Files.newInputStream(store)) {
            KeyStore keys = KeyStore.getInstance("PKCS12");
            keys.load(in, storePassword.toCharArray());
            return keys;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("테스트 키 저장소를 열지 못했다: " + store, e);
        }
    }

    private void writePem(Path target, String type, byte[] der) {
        String body = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(der);
        try {
            Files.writeString(target, "-----BEGIN " + type + "-----\n" + body + "\n-----END " + type + "-----\n",
                    StandardCharsets.US_ASCII);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void keytool(String... arguments) {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "keytool").toString());
        command.addAll(List.of(arguments));
        command.add("-noprompt");
        try {
            Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!process.waitFor(KEYTOOL_TIMEOUT_SECONDS, TimeUnit.SECONDS) || process.exitValue() != 0) {
                process.destroyForcibly();
                throw new IllegalStateException("keytool " + arguments[0] + " 실패: " + output);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
