package it.scannerddt.app;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Legge dal testo riconosciuto sul ticket pesa: ID (N. Progressivo), data e peso netto.
 * Tollera gli errori tipici dell'OCR e i ticket in cui etichetta e valore sono su righe separate.
 * Scritta in Java "puro" per poterla collaudare anche fuori dal telefono.
 */
public final class LetturaTicket {

    private LetturaTicket() {}

    /** Una riga di testo con il suo riquadro sul ticket (sinistra, alto, destra, basso). */
    public static final class Riga {
        final String testo;
        final int l, t, r, b;

        public Riga(String testo, int l, int t, int r, int b) {
            this.testo = testo == null ? "" : testo;
            this.l = l; this.t = t; this.r = r; this.b = b;
        }

        boolean haRiquadro() { return r > l && b > t; }
        int centroY() { return (t + b) / 2; }
    }

    public static final class Dati {
        public final String id;     // es. 6619
        public final String data;   // gg/mm/aaaa oppure ""
        public final String netto;  // kg, solo cifre, es. 20420 oppure ""

        Dati(String id, String data, String netto) {
            this.id = id; this.data = data; this.netto = netto;
        }
    }

    private static final Pattern CHIAVE_ID = Pattern.compile(
            "pr[o0uq]?g\\s*r|gre\\s*ss|ss\\s*iv[o0]|pr[o0]g\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern CHIAVE_DATA = Pattern.compile("\\bd\\s*a\\s*t\\s*a\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern CHIAVE_NETTO = Pattern.compile("n\\s*[e3]\\s*t\\s*t\\s*[o0]", Pattern.CASE_INSENSITIVE);

    private static final Pattern VAL_ID = Pattern.compile("\\d{3,8}");
    private static final Pattern VAL_DATA = Pattern.compile("(\\d{1,2})\\s*[/.\\-]\\s*(\\d{1,2})\\s*[/.\\-]\\s*(\\d{2,4})");
    private static final Pattern VAL_PESO = Pattern.compile("\\d{1,3}(?:[.'’ ]\\d{3})+|\\d+");

    public static Dati leggi(List<Riga> righe, String testoCompleto) {
        String id = cerca(righe, testoCompleto, CHIAVE_ID, VAL_ID);
        String data = normalizzaData(cerca(righe, testoCompleto, CHIAVE_DATA, VAL_DATA));
        if (data.isEmpty()) {
            // nessuna etichetta "DATA": prendo la prima data valida del ticket
            Matcher m = VAL_DATA.matcher(testoCompleto == null ? "" : testoCompleto);
            while (m.find() && data.isEmpty()) data = normalizzaData(m.group());
        }
        String netto = normalizzaPeso(cerca(righe, testoCompleto, CHIAVE_NETTO, VAL_PESO));
        if (netto.length() < 3) netto = ""; // meno di 100 kg: quasi certamente una lettura sbagliata
        return new Dati(id, data, netto);
    }

    /** Cerca il valore: sulla stessa riga dopo l'etichetta, poi a destra alla stessa altezza, poi subito sotto. */
    static String cerca(List<Riga> righe, String testoCompleto, Pattern chiave, Pattern valore) {
        for (Riga riga : righe) {
            Matcher k = chiave.matcher(riga.testo);
            if (!k.find()) continue;
            Matcher v = valore.matcher(riga.testo.substring(k.end()));
            if (v.find()) return v.group();
            if (!riga.haRiquadro()) continue;
            Riga migliore = null;
            for (Riga x : righe) {
                if (x == riga || !x.haRiquadro()) continue;
                if (x.l >= riga.l && x.centroY() >= riga.t && x.centroY() <= riga.b && valore.matcher(x.testo).find()) {
                    if (migliore == null || x.l < migliore.l) migliore = x;
                }
            }
            if (migliore != null) {
                Matcher m = valore.matcher(migliore.testo);
                if (m.find()) return m.group();
            }
            int altezza = riga.b - riga.t;
            Riga sotto = null;
            for (Riga x : righe) {
                if (x == riga || !x.haRiquadro()) continue;
                if (x.t >= riga.b && x.t - riga.b < altezza * 2 && x.r > riga.l
                        && x.l < riga.r + (riga.r - riga.l) && valore.matcher(x.testo).find()) {
                    if (sotto == null || x.t < sotto.t) sotto = x;
                }
            }
            if (sotto != null) {
                Matcher m = valore.matcher(sotto.testo);
                if (m.find()) return m.group();
            }
        }
        // ultima possibilità: testo completo, valore sulla stessa riga o su quella dopo
        String[] linee = (testoCompleto == null ? "" : testoCompleto).split("\n");
        List<String> pulite = new ArrayList<>();
        for (String s : linee) if (!s.trim().isEmpty()) pulite.add(s.trim());
        for (int i = 0; i < pulite.size(); i++) {
            Matcher k = chiave.matcher(pulite.get(i));
            if (!k.find()) continue;
            Matcher v = valore.matcher(pulite.get(i).substring(k.end()));
            if (v.find()) return v.group();
            if (i + 1 < pulite.size()) {
                Matcher v2 = valore.matcher(pulite.get(i + 1));
                if (v2.find()) return v2.group();
            }
        }
        return "";
    }

    /** "30/10/26" -> "30/10/2026". Restituisce "" se non è una data plausibile. */
    public static String normalizzaData(String s) {
        if (s == null) return "";
        Matcher m = VAL_DATA.matcher(s);
        if (!m.find()) return "";
        int g = Integer.parseInt(m.group(1)), me = Integer.parseInt(m.group(2)), a = Integer.parseInt(m.group(3));
        if (m.group(3).length() == 2) a += 2000;
        if (g < 1 || g > 31 || me < 1 || me > 12 || a < 2000 || a > 2099) return "";
        return String.format(Locale.ROOT, "%02d/%02d/%04d", g, me, a);
    }

    /** "20.420" -> "20420". */
    public static String normalizzaPeso(String s) {
        return s == null ? "" : s.replaceAll("[^0-9]", "");
    }
}
