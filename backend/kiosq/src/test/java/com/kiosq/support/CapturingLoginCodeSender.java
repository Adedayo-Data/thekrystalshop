package com.kiosq.support;

import com.kiosq.auth.entity.LoginCode.Purpose;
import com.kiosq.auth.service.LoginCodeSender;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** Test double: remembers every code that would have been emailed. */
public class CapturingLoginCodeSender implements LoginCodeSender {

    public record Sent(String email, String code, Purpose purpose) {
    }

    private final List<Sent> all = new CopyOnWriteArrayList<>();
    private final Map<String, String> latest = new ConcurrentHashMap<>();

    @Override
    public boolean send(String email, String code, Purpose purpose) {
        all.add(new Sent(email, code, purpose));
        latest.put(email + "|" + purpose, code);
        return true;
    }

    /** The newest code sent to this address for this purpose, or null. */
    public String latest(String email, Purpose purpose) {
        return latest.get(email + "|" + purpose);
    }

    public int sentCount() {
        return all.size();
    }

    public void clear() {
        all.clear();
        latest.clear();
    }
}
