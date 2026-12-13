package com.taskflow.shared.infrastructure.persistence;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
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
    private static final Duration KEYTOOL_TIMEOUT = Duration.ofSeconds(60);
    /** 강제 종료(SIGKILL) 뒤 회수를 기다리는 한도. */
    private static final Duration KILL_GRACE = Duration.ofSeconds(10);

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

    /**
     * 인증서(PEM)의 SAN 값들 — DNS 이름과 IP 주소(문자열 그대로). 테스트가 "이 주소는 인증서에 없다"를 발급된 인증서에서 직접 확인한다.
     */
    static List<String> subjectAlternativeNames(Path certificatePem) {
        try (InputStream in = Files.newInputStream(certificatePem)) {
            X509Certificate certificate = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(in);
            Collection<List<?>> names = certificate.getSubjectAlternativeNames();
            List<String> values = new ArrayList<>();
            if (names != null) {
                for (List<?> name : names) {
                    values.add(String.valueOf(name.get(1)));
                }
            }
            return values;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("인증서를 읽지 못했다: " + certificatePem, e);
        }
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
        int exitCode = runBounded(command, directory.resolve(name + "-keytool.log"), KEYTOOL_TIMEOUT);
        if (exitCode != 0) {
            throw new IllegalStateException("keytool " + arguments[0] + " 실패(exit " + exitCode + "): "
                    + readOutput(directory.resolve(name + "-keytool.log")));
        }
    }

    /**
     * 자식 프로세스를 {@code timeout} 안에 끝낸다(P8-FIX-B2 ①) — stdin 은 시작 직후 닫고(프롬프트가 있어도 EOF 를 받아 멈추지 않는다),
     * stdout·stderr 는 파이프 대신 {@code output} 파일로 보낸다(파이프를 끝까지 읽느라 시간 제한 전에 막히지 않게). 시간을 넘기면
     * {@code destroyForcibly} 로 죽이고 회수까지 기다린 뒤 {@link TimedOut} 을 던진다 — 떠도는 자식 프로세스를 남기지 않는다.
     *
     * @return 자식의 종료 코드
     */
    static int runBounded(List<String> command, Path output, Duration timeout) {
        Process process;
        try {
            process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile()).start();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return awaitBounded(process, command.get(0), output, timeout);
    }

    /**
     * {@link #runBounded} 의 기다림과 정리 — 시작한 자식 하나를 받는다(테스트가 회수되지 않는 가짜 {@link Process} 를 넣을 수 있게 나눴다).
     * 실패(시간 초과·stdin 닫기 실패·인터럽트) 뒤의 강제 종료·회수가 다시 실패해도 <b>원래 실패</b>를 던지고, 회수 실패는 그 예외의
     * {@code getSuppressed()} 에 남긴다(P8-FIX-B5 ⑥ — P8-FIX-B2 리뷰 R6: 고치기 전에는 회수 실패가 원래 예외를 덮었다).
     */
    static int awaitBounded(Process process, String program, Path output, Duration timeout) {
        try {
            process.getOutputStream().close();
            if (process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                return process.exitValue();
            }
            RuntimeException reapFailure = tryKillAndReap(process);
            throw withSuppressed(new TimedOut(program, timeout, process.pid(), readOutput(output)), reapFailure);
        } catch (IOException e) {
            throw withSuppressed(new UncheckedIOException(e), tryKillAndReap(process));
        } catch (InterruptedException e) {
            RuntimeException reapFailure = tryKillAndReap(process); // 인터럽트 표시를 되살리기 전에 — 회수의 waitFor 가 바로 끝나지 않게
            Thread.currentThread().interrupt();
            throw withSuppressed(new IllegalStateException(e), reapFailure);
        }
    }

    /** 강제 종료·회수 — 실패하면 그 예외를 돌려준다(던지지 않는다), 성공하면 {@code null}. */
    private static RuntimeException tryKillAndReap(Process process) {
        try {
            killAndReap(process);
            return null;
        } catch (RuntimeException reapFailure) {
            return reapFailure;
        }
    }

    private static RuntimeException withSuppressed(RuntimeException original, RuntimeException reapFailure) {
        if (reapFailure != null) {
            original.addSuppressed(reapFailure);
        }
        return original;
    }

    private static void killAndReap(Process process) {
        process.destroyForcibly();
        try {
            if (!process.waitFor(KILL_GRACE.toMillis(), TimeUnit.MILLISECONDS)) {
                throw new IllegalStateException("강제 종료한 자식 프로세스가 끝나지 않았다: pid " + process.pid());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String readOutput(Path output) {
        try {
            return Files.exists(output) ? Files.readString(output, StandardCharsets.UTF_8) : "";
        } catch (IOException e) {
            return "(출력을 읽지 못했다: " + e.getMessage() + ")";
        }
    }

    /** 시간 제한을 넘겨 강제 종료한 자식 — {@link #pid()} 는 죽인 프로세스(테스트가 살아 있지 않음을 확인한다). */
    static final class TimedOut extends IllegalStateException {

        private final long pid;

        TimedOut(String program, Duration timeout, long pid, String output) {
            super(program + " 이(가) " + timeout.toMillis() + " ms 안에 끝나지 않아 강제 종료했다(pid " + pid + "): " + output);
            this.pid = pid;
        }

        long pid() {
            return pid;
        }
    }
}
