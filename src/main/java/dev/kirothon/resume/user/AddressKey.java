package dev.kirothon.resume.user;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * 접속 주소를 상한 계산용 키로 바꾼다. IPv6는 한 가입자가 /64 전체를 쓰는 일이 흔해서 주소 하나가 아니라
 * 앞 64비트로 묶는다(주소를 바꿔 가며 상한을 피하지 못하게). IPv4와 그 밖의 값은 그대로 쓴다.
 */
public final class AddressKey {
    private static final Pattern V6_LITERAL = Pattern.compile("[0-9a-fA-F:.]+");

    private AddressKey() {
    }

    public static String of(String address) {
        if (address == null) {
            return "";
        }
        int zone = address.indexOf('%');
        String a = zone >= 0 ? address.substring(0, zone) : address;
        // 숫자 주소 모양일 때만 해석한다(이름이면 조회가 일어나므로 건드리지 않는다).
        if (a.indexOf(':') < 0 || !V6_LITERAL.matcher(a).matches()) {
            return address;
        }
        try {
            InetAddress parsed = InetAddress.getByName(a);
            if (parsed instanceof Inet6Address v6) {
                return HexFormat.of().formatHex(v6.getAddress(), 0, 8) + "/64";
            }
            return parsed.getHostAddress();
        } catch (UnknownHostException e) {
            return address;
        }
    }
}
