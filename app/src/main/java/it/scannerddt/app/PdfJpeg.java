package it.scannerddt.app;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/**
 * Crea un PDF con una pagina per ogni immagine JPEG.
 * I JPEG vengono incorporati così come sono (filtro DCTDecode): il file resta piccolo
 * e la qualità è quella scelta in compressione.
 */
public final class PdfJpeg {

    private PdfJpeg() {}

    /** Una pagina: JPEG a 3 canali (come lo produce Bitmap.compress) e sue dimensioni in pixel. */
    public static final class Pagina {
        public final byte[] jpeg;
        public final int larghezza;
        public final int altezza;

        public Pagina(byte[] jpeg, int larghezza, int altezza) {
            this.jpeg = jpeg;
            this.larghezza = larghezza;
            this.altezza = altezza;
        }
    }

    public static void scrivi(List<Pagina> pagine, OutputStream destinazione) throws IOException {
        scrivi(pagine, destinazione, null, null);
    }

    /**
     * Come sopra, con titolo e soggetto nelle proprietà del PDF.
     * Il soggetto porta i dati letti dal ticket (JSON), che il programma sul PC rilegge.
     */
    public static void scrivi(List<Pagina> pagine, OutputStream destinazione, String titolo, String soggetto) throws IOException {
        if (pagine.isEmpty()) throw new IOException("Nessuna pagina");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int n = pagine.size();
        int totale = 2 + 3 * n + 1; // catalogo, albero pagine, per ogni pagina: pagina, immagine, contenuto; infine le proprietà
        long[] posizioni = new long[totale + 1];

        out.write(new byte[]{'%', 'P', 'D', 'F', '-', '1', '.', '4', '\n', '%', (byte) 0xE2, (byte) 0xE3, (byte) 0xCF, (byte) 0xD3, '\n'});

        posizioni[1] = out.size();
        testo(out, "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n");

        StringBuilder figli = new StringBuilder();
        for (int i = 0; i < n; i++) figli.append(3 + 3 * i).append(" 0 R ");
        posizioni[2] = out.size();
        testo(out, "2 0 obj\n<< /Type /Pages /Kids [ " + figli + "] /Count " + n + " >>\nendobj\n");

        for (int i = 0; i < n; i++) {
            Pagina p = pagine.get(i);
            int oggPagina = 3 + 3 * i, oggImmagine = 4 + 3 * i, oggContenuto = 5 + 3 * i;
            // pagina larga come un A4 (595 punti), alta in proporzione all'immagine
            float lp = 595f;
            float hp = 595f * p.altezza / p.larghezza;
            String lps = String.format(Locale.US, "%.2f", lp);
            String hps = String.format(Locale.US, "%.2f", hp);

            posizioni[oggPagina] = out.size();
            testo(out, oggPagina + " 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 " + lps + " " + hps + "]"
                    + " /Resources << /XObject << /Im0 " + oggImmagine + " 0 R >> >>"
                    + " /Contents " + oggContenuto + " 0 R >>\nendobj\n");

            posizioni[oggImmagine] = out.size();
            testo(out, oggImmagine + " 0 obj\n<< /Type /XObject /Subtype /Image /Width " + p.larghezza
                    + " /Height " + p.altezza + " /ColorSpace /DeviceRGB /BitsPerComponent 8"
                    + " /Filter /DCTDecode /Length " + p.jpeg.length + " >>\nstream\n");
            out.write(p.jpeg);
            testo(out, "\nendstream\nendobj\n");

            byte[] contenuto = ("q " + lps + " 0 0 " + hps + " 0 0 cm /Im0 Do Q").getBytes(StandardCharsets.US_ASCII);
            posizioni[oggContenuto] = out.size();
            testo(out, oggContenuto + " 0 obj\n<< /Length " + contenuto.length + " >>\nstream\n");
            out.write(contenuto);
            testo(out, "\nendstream\nendobj\n");
        }

        int oggInfo = totale;
        posizioni[oggInfo] = out.size();
        testo(out, oggInfo + " 0 obj\n<< /Producer (Scanner DDT)"
                + (titolo != null ? " /Title (" + stringaPdf(titolo) + ")" : "")
                + (soggetto != null ? " /Subject (" + stringaPdf(soggetto) + ")" : "")
                + " >>\nendobj\n");

        long xref = out.size();
        StringBuilder x = new StringBuilder();
        x.append("xref\n0 ").append(totale + 1).append("\n0000000000 65535 f \n");
        for (int i = 1; i <= totale; i++) x.append(String.format(Locale.US, "%010d 00000 n \n", posizioni[i]));
        x.append("trailer\n<< /Size ").append(totale + 1).append(" /Root 1 0 R /Info ").append(oggInfo).append(" 0 R >>\nstartxref\n").append(xref).append("\n%%EOF\n");
        testo(out, x.toString());

        out.writeTo(destinazione);
    }

    /** Stringa PDF tra parentesi: solo ASCII, con \\ ( ) protetti. */
    private static String stringaPdf(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (c == '\\' || c == '(' || c == ')') b.append('\\').append(c);
            else if (c >= 32 && c < 127) b.append(c);
            else b.append('?');
        }
        return b.toString();
    }

    private static void testo(ByteArrayOutputStream out, String s) throws IOException {
        out.write(s.getBytes(StandardCharsets.US_ASCII));
    }
}
