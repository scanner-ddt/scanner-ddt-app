package it.scannerddt.app

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.os.Build
import android.widget.CheckBox
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min
import android.content.SharedPreferences
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.util.Base64
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.ActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** Dove GitHub pubblica l'ultima versione dell'app. */
const val URL_RELEASE = "https://api.github.com/repos/scanner-ddt/scanner-ddt-app/releases/tags/ultima"

/** Errore restituito dallo script (es. PIN errato, ticket duplicato): non va ritentato. */
class ErroreServer(msg: String) : Exception(msg)

class MainActivity : AppCompatActivity() {

    private val io = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var prefs: SharedPreferences

    private var fogliScansione: List<PdfJpeg.Pagina>? = null
    private var pagineScansione = 0
    private var sigla = ""

    private lateinit var tvSigla: TextView
    private lateinit var tvInfo: TextView
    private lateinit var tvConteggio: TextView
    private lateinit var boxRisultato: LinearLayout
    private lateinit var imgTicket: ImageView
    private lateinit var tvPagine: TextView
    private lateinit var etProgressivo: EditText
    private lateinit var etData: EditText
    private lateinit var etNetto: EditText
    private lateinit var tvOcr: TextView
    private lateinit var tvNome: TextView
    private lateinit var btnCarica: Button
    private lateinit var llLista: LinearLayout
    private lateinit var tvVuoto: TextView
    private lateinit var btnInviaOra: Button
    private lateinit var tvStato: TextView
    private lateinit var cbGrigi: CheckBox
    private lateinit var btnNuovaVersione: Button
    private lateinit var tvVersione: TextView
    private var linkAggiornamento: String? = null

    private val scanner = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { res -> scansioneCompletata(res) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = getSharedPreferences("ddt", MODE_PRIVATE)
        sigla = prefs.getString("sigla", "") ?: ""

        tvSigla = findViewById(R.id.tvSigla)
        tvInfo = findViewById(R.id.tvInfo)
        tvConteggio = findViewById(R.id.tvConteggio)
        boxRisultato = findViewById(R.id.boxRisultato)
        imgTicket = findViewById(R.id.imgTicket)
        tvPagine = findViewById(R.id.tvPagine)
        etProgressivo = findViewById(R.id.etProgressivo)
        etData = findViewById(R.id.etData)
        etNetto = findViewById(R.id.etNetto)
        tvOcr = findViewById(R.id.tvOcr)
        tvNome = findViewById(R.id.tvNome)
        btnCarica = findViewById(R.id.btnCarica)
        llLista = findViewById(R.id.llLista)
        tvVuoto = findViewById(R.id.tvVuoto)
        btnInviaOra = findViewById(R.id.btnInviaOra)
        tvStato = findViewById(R.id.tvStato)
        cbGrigi = findViewById(R.id.cbGrigi)
        btnNuovaVersione = findViewById(R.id.btnNuovaVersione)
        tvVersione = findViewById(R.id.tvVersione)

        cbGrigi.isChecked = prefs.getBoolean("grigi", true)
        cbGrigi.setOnCheckedChangeListener { _, v -> prefs.edit().putBoolean("grigi", v).apply() }
        tvVersione.text = "Versione build ${versioneApp()}"
        btnNuovaVersione.setOnClickListener { scaricaAggiornamento() }
        findViewById<Button>(R.id.btnControllaAgg).setOnClickListener { controllaAggiornamenti(true) }

        findViewById<Button>(R.id.btnScansiona).setOnClickListener { avviaScanner() }
        findViewById<Button>(R.id.btnImpostazioni).setOnClickListener { chiediPassword() }
        findViewById<Button>(R.id.btnAggiorna).setOnClickListener { aggiorna() }
        btnCarica.setOnClickListener { carica() }
        btnInviaOra.setOnClickListener { confermaInvio() }
        etProgressivo.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { aggiornaNome() }
        })

        tvSigla.text = sigla.ifEmpty { "—" }
        if (!configurata()) apriImpostazioni()
        controllaAggiornamenti(false)
    }

    override fun onResume() {
        super.onResume()
        aggiorna()
    }

    // ---------------------------------------------------------------- scanner

    private fun avviaScanner() {
        val opzioni = GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(10)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build()
        GmsDocumentScanning.getClient(opzioni)
            .getStartScanIntent(this)
            .addOnSuccessListener { sender ->
                scanner.launch(IntentSenderRequest.Builder(sender).build())
            }
            .addOnFailureListener { e ->
                avviso("Scanner non disponibile: ${e.message}. Controlla che Google Play Services sia aggiornato.")
            }
    }

    private fun scansioneCompletata(res: ActivityResult) {
        if (res.resultCode != Activity.RESULT_OK) return
        val risultato = GmsDocumentScanningResult.fromActivityResultIntent(res.data)
        val pagine = risultato?.pages
        if (pagine.isNullOrEmpty()) {
            avviso("Scansione non riuscita, riprova.")
            return
        }
        val uris = pagine.map { it.imageUri }
        val ticket = uris.last()
        val grigi = cbGrigi.isChecked
        fogliScansione = null
        pagineScansione = uris.size
        boxRisultato.visibility = View.VISIBLE
        tvPagine.text = "Preparo le pagine…"
        mostraMiniatura(ticket)
        etProgressivo.setText("")
        etData.setText("")
        etNetto.setText("")
        leggiTicket(ticket)
        aggiornaNome()
        io.execute {
            try {
                val fogli = uris.map { preparaPagina(it, grigi) }
                val kb = fogli.sumOf { it.jpeg.size } / 1024
                ui.post {
                    fogliScansione = fogli
                    tvPagine.text = if (uris.size == 1)
                        "1 pagina: serve anche il ticket come ultima pagina!"
                    else "${uris.size} pagine (DDT + ticket) · circa $kb KB"
                    aggiornaNome()
                }
            } catch (e: Exception) {
                ui.post { avviso("Non riesco a preparare il PDF: ${e.message}") }
            }
        }
    }

    /** Riduce la pagina a max 2000 pixel, la converte in grigi se richiesto e la comprime in JPEG. */
    private fun preparaPagina(uri: Uri, grigi: Boolean): PdfJpeg.Pagina {
        val dim = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, dim) }
        var campione = 1
        while (max(dim.outWidth, dim.outHeight) / campione > 4000) campione *= 2
        val orig = contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = campione })
        } ?: throw IOException("Pagina non leggibile")
        val scala = min(1f, 2000f / max(orig.width, orig.height))
        val w = max(1, (orig.width * scala).toInt())
        val h = max(1, (orig.height * scala).toInt())
        val dest = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val tela = Canvas(dest)
        tela.drawColor(Color.WHITE)
        val pennello = Paint(Paint.FILTER_BITMAP_FLAG)
        if (grigi) pennello.colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
        tela.drawBitmap(orig, null, Rect(0, 0, w, h), pennello)
        val jpeg = ByteArrayOutputStream()
        dest.compress(Bitmap.CompressFormat.JPEG, 82, jpeg)
        orig.recycle()
        dest.recycle()
        return PdfJpeg.Pagina(jpeg.toByteArray(), w, h)
    }

    private fun mostraMiniatura(uri: Uri) {
        try {
            val opt = BitmapFactory.Options().apply { inSampleSize = 8 }
            contentResolver.openInputStream(uri)?.use {
                imgTicket.setImageBitmap(BitmapFactory.decodeStream(it, null, opt))
            }
        } catch (_: Exception) {
        }
    }

    // ------------------------------------------------- lettura N. Progressivo

    private fun leggiTicket(uri: Uri) {
        tvOcr.text = "Leggo ID, data e peso netto dal ticket…"
        val immagine = try {
            InputImage.fromFilePath(this, uri)
        } catch (e: Exception) {
            tvOcr.text = "Non riesco a leggere il ticket: compila i dati a mano."
            return
        }
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            .process(immagine)
            .addOnSuccessListener { testo ->
                val righe = ArrayList<LetturaTicket.Riga>()
                for (b in testo.textBlocks) for (l in b.lines) {
                    val r = l.boundingBox
                    righe.add(LetturaTicket.Riga(l.text, r?.left ?: 0, r?.top ?: 0, r?.right ?: 0, r?.bottom ?: 0))
                }
                val d = LetturaTicket.leggi(righe, testo.text)
                if (d.id.isNotEmpty()) etProgressivo.setText(d.id)
                if (d.data.isNotEmpty()) etData.setText(d.data)
                if (d.netto.isNotEmpty()) etNetto.setText(d.netto)
                val mancano = listOfNotNull(
                    if (d.id.isEmpty()) "ID" else null,
                    if (d.data.isEmpty()) "data" else null,
                    if (d.netto.isEmpty()) "peso netto" else null
                )
                tvOcr.text = if (mancano.isEmpty()) "Dati letti dal ticket: controlla che siano giusti."
                else "Non trovo: ${mancano.joinToString(", ")}. Compila a mano."
            }
            .addOnFailureListener {
                tvOcr.text = "Lettura non riuscita: compila i dati a mano."
            }
    }

    private fun codice(): String =
        etProgressivo.text.toString().trim().uppercase().replace(Regex("[^A-Z0-9-]"), "")

    private fun aggiornaNome() {
        val c = codice()
        val pronto = fogliScansione != null && c.isNotEmpty() && sigla.length == 2
        tvNome.visibility = if (boxRisultato.visibility == View.VISIBLE) View.VISIBLE else View.GONE
        tvNome.text = "${sigla.ifEmpty { "??" }}_${c.ifEmpty { "…" }}.pdf"
        btnCarica.isEnabled = pronto
    }

    // ------------------------------------------------------------ caricamento

    private fun carica() {
        val fogli = fogliScansione ?: return
        val dataScritta = etData.text.toString().trim()
        val data = if (dataScritta.isEmpty()) "" else LetturaTicket.normalizzaData(dataScritta)
        if (dataScritta.isNotEmpty() && data.isEmpty()) {
            avviso("La data \"$dataScritta\" non è valida: scrivila come gg/mm/aaaa.")
            return
        }
        val netto = LetturaTicket.normalizzaPeso(etNetto.text.toString())
        val nome = "${sigla}_${codice()}.pdf"
        val pagine = fogli.size
        val soggetto = JSONObject().put("id", codice()).put("data", data).put("netto", netto).toString()
        btnCarica.isEnabled = false
        btnCarica.text = "Carico…"
        io.execute {
            val bytes = try {
                val buf = ByteArrayOutputStream()
                PdfJpeg.scrivi(fogli, buf, nome.removeSuffix(".pdf"), soggetto)
                buf.toByteArray()
            } catch (e: Exception) {
                ui.post {
                    btnCarica.text = "Salva e metti in coda"
                    aggiornaNome()
                    avviso("Non riesco a creare il PDF: ${e.message}")
                }
                return@execute
            }
            try {
                caricaPdf(nome, bytes, pagine)
                ui.post {
                    toast("$nome messo in coda")
                    azzera()
                    aggiorna()
                }
            } catch (e: ErroreServer) {
                ui.post {
                    btnCarica.text = "Salva e metti in coda"
                    aggiornaNome()
                    avviso(e.message ?: "Errore")
                }
            } catch (e: Exception) {
                // nessuna connessione: lo salvo sul telefono e lo carico appena possibile
                File(cartellaCoda(), nome).writeBytes(bytes)
                ui.post {
                    avviso("Nessuna connessione: $nome è salvato sul telefono e verrà caricato appena possibile.")
                    azzera()
                    aggiorna()
                }
            }
        }
    }

    private fun caricaPdf(nome: String, bytes: ByteArray, pagine: Int) {
        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        chiama("caricaPdf", nome, b64, pagine)
    }

    private fun azzera() {
        fogliScansione = null
        pagineScansione = 0
        etProgressivo.setText("")
        etData.setText("")
        etNetto.setText("")
        tvOcr.text = ""
        imgTicket.setImageDrawable(null)
        boxRisultato.visibility = View.GONE
        btnCarica.text = "Salva e metti in coda"
        aggiornaNome()
    }

    private fun cartellaCoda(): File = File(filesDir, "coda").apply { mkdirs() }

    /** Prova a caricare i PDF rimasti sul telefono. Va chiamata nel thread io. */
    private fun svuotaCoda(): Int {
        var caricati = 0
        cartellaCoda().listFiles()?.forEach { f ->
            try {
                caricaPdf(f.name, f.readBytes(), 0)
                f.delete()
                caricati++
            } catch (e: ErroreServer) {
                if ((e.message ?: "").contains("Esiste già")) f.delete()
            } catch (_: Exception) {
                return caricati // ancora senza rete
            }
        }
        return caricati
    }

    // ---------------------------------------------------------- stato e lista

    private fun aggiorna() {
        if (!configurata()) {
            tvInfo.text = "Configura le impostazioni per collegare l'app"
            return
        }
        tvStato.text = "Aggiorno…"
        io.execute {
            try {
                val dalTelefono = svuotaCoda()
                val st = chiama("stato") as JSONObject
                ui.post {
                    mostraStato(st)
                    if (dalTelefono > 0) toast("$dalTelefono DDT caricati dal telefono")
                }
            } catch (e: Exception) {
                val inCoda = cartellaCoda().listFiles()?.size ?: 0
                ui.post {
                    tvStato.text = "Non collegato: ${e.message}" +
                        if (inCoda > 0) "\n$inCoda DDT salvati sul telefono, in attesa di rete." else ""
                }
            }
        }
    }

    private fun mostraStato(st: JSONObject) {
        val imp = st.getJSONObject("impostazioni")
        sigla = imp.optString("sigla", "")
        prefs.edit().putString("sigla", sigla).apply()
        val ora = imp.optString("ora", "")
        val dest = imp.optJSONArray("dest") ?: JSONArray()
        val elencoDest = (0 until dest.length()).joinToString(", ") { dest.getString(it) }
        tvSigla.text = sigla.ifEmpty { "—" }
        tvInfo.text = "Invio automatico ogni giorno alle $ora\na ${elencoDest.ifEmpty { "nessun destinatario" }}"

        val oggi = st.optJSONArray("oggi") ?: JSONArray()
        tvConteggio.text = oggi.length().toString()
        llLista.removeAllViews()
        val ordinati = (0 until oggi.length()).map { oggi.getJSONObject(it) }
            .sortedBy { o -> o.optString("nome").replace(Regex("\\d+")) { it.value.padStart(12, '0') } }
        for (o in ordinati) {
            llLista.addView(riga(o.optString("nome"), o.optString("ora"), o.optInt("kb")))
        }
        tvVuoto.visibility = if (oggi.length() == 0) View.VISIBLE else View.GONE
        btnInviaOra.isEnabled = oggi.length() > 0
        val inCoda = cartellaCoda().listFiles()?.size ?: 0
        tvStato.text = "Collegato" + if (inCoda > 0) " · $inCoda DDT ancora sul telefono" else ""
        aggiornaNome()
    }

    private fun riga(nome: String, ora: String, kb: Int): View {
        // riga come nell'elenco del programma PC: pallino ambra (in attesa), nome in grassetto, dettagli in grigio
        val dp = resources.displayMetrics.density
        val contenitore = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (llLista.childCount > 0) {
            contenitore.addView(View(this).apply {
                setBackgroundColor(getColor(R.color.bordo))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (1 * dp).toInt())
            })
        }
        val v = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(0, (10 * dp).toInt(), 0, (10 * dp).toInt())
        }
        val pallino = View(this).apply {
            setBackgroundResource(R.drawable.pallino_ambra)
            layoutParams = LinearLayout.LayoutParams((10 * dp).toInt(), (10 * dp).toInt()).apply {
                marginEnd = (12 * dp).toInt()
            }
        }
        val testi = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        testi.addView(TextView(this).apply {
            text = nome
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(getColor(R.color.inchiostro))
        })
        testi.addView(TextView(this).apply {
            text = "$ora · $kb KB"
            textSize = 13f
            setTextColor(getColor(R.color.grigio))
        })
        val elimina = Button(this, null, android.R.attr.borderlessButtonStyle).apply {
            text = "Elimina"
            setTextColor(getColor(R.color.rosso))
            setOnClickListener { confermaElimina(nome) }
        }
        v.addView(pallino)
        v.addView(testi)
        v.addView(elimina)
        contenitore.addView(v)
        return contenitore
    }

    private fun confermaElimina(nome: String) {
        AlertDialog.Builder(this)
            .setTitle("Eliminare $nome?")
            .setMessage("Il PDF non verrà inviato.")
            .setPositiveButton("Elimina") { _, _ ->
                io.execute {
                    try {
                        chiama("eliminaPdf", nome)
                        ui.post { toast("$nome eliminato"); aggiorna() }
                    } catch (e: Exception) {
                        ui.post { avviso(e.message ?: "Errore") }
                    }
                }
            }
            .setNegativeButton("Annulla", null)
            .show()
    }

    private fun confermaInvio() {
        AlertDialog.Builder(this)
            .setTitle("Inviare subito i DDT in attesa?")
            .setMessage("Partirà la mail con i PDF ai destinatari impostati.")
            .setPositiveButton("Invia") { _, _ ->
                io.execute {
                    try {
                        val r = chiama("inviaOra") as JSONObject
                        ui.post { toast("Inviati ${r.optInt("inviati")} DDT"); aggiorna() }
                    } catch (e: Exception) {
                        ui.post { avviso(e.message ?: "Errore") }
                    }
                }
            }
            .setNegativeButton("Annulla", null)
            .show()
    }

    // ------------------------------------------------------------ impostazioni

    /** Le impostazioni si aprono solo con il PIN dello script (tranne alla prima configurazione). */
    private fun chiediPassword() {
        if (!configurata()) { apriImpostazioni(); return }
        val campo = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = "PIN"
        }
        val box = LinearLayout(this).apply { setPadding(60, 20, 60, 0); addView(campo) }
        AlertDialog.Builder(this)
            .setTitle("Inserisci il PIN")
            .setMessage("Serve per modificare le impostazioni.")
            .setView(box)
            .setPositiveButton("Apri") { _, _ ->
                if (campo.text.toString().trim() == prefs.getString("pin", "")) apriImpostazioni()
                else toast("PIN errato")
            }
            .setNegativeButton("Annulla", null)
            .show()
    }

    @Suppress("DEPRECATION")
    private fun versioneApp(): Long {
        val info = packageManager.getPackageInfo(packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
    }

    /** Controlla su GitHub se c'è una build più recente di quella installata. */
    private fun controllaAggiornamenti(manuale: Boolean) {
        if (manuale) toast("Controllo gli aggiornamenti…")
        io.execute {
            try {
                val c = URL(URL_RELEASE).openConnection() as HttpURLConnection
                c.setRequestProperty("User-Agent", "ScannerDDT")
                c.setRequestProperty("Accept", "application/vnd.github+json")
                c.connectTimeout = 15000
                c.readTimeout = 15000
                if (c.responseCode != 200) throw IOException("risposta ${c.responseCode}")
                val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                c.disconnect()
                val build = Regex("build (\\d+)").find(j.optString("body"))?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                val assets = j.optJSONArray("assets") ?: JSONArray()
                val link = if (assets.length() > 0) assets.getJSONObject(0).optString("browser_download_url") else ""
                ui.post {
                    if (build > versioneApp() && link.isNotEmpty()) {
                        linkAggiornamento = link
                        btnNuovaVersione.text = "Nuova versione disponibile (build $build): tocca per aggiornare"
                        btnNuovaVersione.visibility = View.VISIBLE
                        if (manuale) scaricaAggiornamento()
                    } else {
                        btnNuovaVersione.visibility = View.GONE
                        if (manuale) toast("Hai già l'ultima versione (build ${versioneApp()})")
                    }
                }
            } catch (e: Exception) {
                if (manuale) ui.post { toast("Controllo non riuscito: ${e.message}") }
            }
        }
    }

    private fun scaricaAggiornamento() {
        val link = linkAggiornamento ?: return
        AlertDialog.Builder(this)
            .setTitle("Aggiornare l'app?")
            .setMessage("Si scarica la nuova versione. Al termine apri il file e tocca \"Aggiorna\": le impostazioni restano.")
            .setPositiveButton("Scarica") { _, _ -> startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) }
            .setNegativeButton("Più tardi", null)
            .show()
    }

    private fun configurata() =
        !prefs.getString("url", "").isNullOrEmpty() && !prefs.getString("pin", "").isNullOrEmpty()

    private fun apriImpostazioni() {
        val v = LayoutInflater.from(this).inflate(R.layout.dialog_impostazioni, null)
        val etUrl = v.findViewById<EditText>(R.id.etUrl)
        val etPin = v.findViewById<EditText>(R.id.etPin)
        val etSigla = v.findViewById<EditText>(R.id.etSigla)
        val etDest = v.findViewById<EditText>(R.id.etDest)
        val etOra = v.findViewById<EditText>(R.id.etOra)
        etUrl.setText(prefs.getString("url", ""))
        etPin.setText(prefs.getString("pin", ""))
        etSigla.setText(sigla)
        // i dati dello script li leggo al volo, se l'app è già collegata
        if (configurata()) io.execute {
            try {
                val imp = (chiama("stato") as JSONObject).getJSONObject("impostazioni")
                val d = imp.optJSONArray("dest") ?: JSONArray()
                ui.post {
                    etSigla.setText(imp.optString("sigla"))
                    etDest.setText((0 until d.length()).joinToString("\n") { d.getString(it) })
                    etOra.setText(imp.optString("ora"))
                }
            } catch (_: Exception) {
            }
        }
        val dlg = AlertDialog.Builder(this)
            .setTitle("Impostazioni")
            .setView(v)
            .setPositiveButton("Salva", null)
            .setNegativeButton("Chiudi", null)
            .create()
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val url = etUrl.text.toString().trim()
                val pin = etPin.text.toString().trim()
                if (!Regex("^https://script\\.google\\.com/.+/exec$").matches(url)) {
                    toast("L'indirizzo deve iniziare con https://script.google.com/ e finire con /exec")
                    return@setOnClickListener
                }
                if (pin.isEmpty()) { toast("Inserisci il PIN"); return@setOnClickListener }
                prefs.edit().putString("url", url).putString("pin", pin).apply()
                val s = etSigla.text.toString().trim().uppercase()
                val dest = etDest.text.toString().split(Regex("[\\s,;]+")).filter { it.isNotEmpty() }
                val ora = etOra.text.toString().trim()
                dlg.dismiss()
                if (s.length == 2 && dest.isNotEmpty() && Regex("^\\d\\d:\\d\\d$").matches(ora)) {
                    io.execute {
                        try {
                            val imp = JSONObject()
                                .put("sigla", s)
                                .put("dest", JSONArray(dest))
                                .put("ora", ora)
                            chiama("salvaImpostazioni", imp)
                            ui.post { toast("Impostazioni salvate"); aggiorna() }
                        } catch (e: Exception) {
                            ui.post { avviso("Collegamento salvato, ma le impostazioni dello script no: ${e.message}") }
                        }
                    }
                } else {
                    aggiorna()
                }
            }
        }
        dlg.show()
    }

    // ------------------------------------------------- comunicazione script

    /** Chiama una funzione dello script (doPost). Il PIN viene aggiunto come primo argomento. */
    private fun chiama(fn: String, vararg argomenti: Any): Any? {
        val args = JSONArray().put(prefs.getString("pin", ""))
        argomenti.forEach { args.put(it) }
        val corpo = JSONObject().put("fn", fn).put("args", args).toString().toByteArray(Charsets.UTF_8)

        var c = URL(prefs.getString("url", "")).openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.instanceFollowRedirects = false
        c.connectTimeout = 20000
        c.readTimeout = 90000
        c.setRequestProperty("Content-Type", "text/plain; charset=utf-8")
        c.outputStream.use { it.write(corpo) }

        // Apps Script risponde con un reindirizzamento: la risposta si legge con un GET
        var salti = 0
        while (c.responseCode in 301..303 || c.responseCode == 307 || c.responseCode == 308) {
            val dove = c.getHeaderField("Location") ?: break
            c.disconnect()
            c = URL(dove).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 20000
            c.readTimeout = 90000
            if (++salti > 5) throw IOException("Troppi reindirizzamenti")
        }
        if (c.responseCode != 200) throw IOException("Risposta ${c.responseCode} dallo script")
        val testo = c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        c.disconnect()
        val j = try {
            JSONObject(testo)
        } catch (e: Exception) {
            throw ErroreServer("Risposta non valida: controlla l'indirizzo dello script e che il deployment sia aggiornato.")
        }
        if (!j.optBoolean("ok")) throw ErroreServer(j.optString("error", "Errore dello script"))
        return j.opt("data")
    }

    // ------------------------------------------------------------- utilità

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_LONG).show()

    private fun avviso(m: String) {
        AlertDialog.Builder(this).setMessage(m).setPositiveButton("OK", null).show()
    }
}
