package org.firetvcontroller.android;

import java.text.Normalizer;

final class RemoteText {
    static final int LIMIT = 500;

    static String plain(String text) {
        String singleLine = text.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ').replace('\t', ' ');
        String decomposed = Normalizer.normalize(singleLine, Normalizer.Form.NFD);
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < decomposed.length(); i++) {
            char character = decomposed.charAt(i);
            if (character >= 32 && character <= 126) result.append(character);
        }
        return result.toString();
    }

    static RemoteText delta(String acknowledged, String desired) {
        int prefix = 0;
        int limit = Math.min(acknowledged.length(), desired.length());
        while (prefix < limit && acknowledged.charAt(prefix) == desired.charAt(prefix)) prefix++;
        return new RemoteText(acknowledged.length() - prefix, desired.substring(prefix));
    }

    final int erase;
    final String append;

    private RemoteText(int erase, String append) {
        this.erase = erase;
        this.append = append;
    }

    boolean empty() { return erase == 0 && append.isEmpty(); }
}
