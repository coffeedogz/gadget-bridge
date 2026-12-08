package nodomain.freeyourgadget.gadgetbridge.service.devices.huami.zeppos.services;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/** Minimal OpenAI-compatible chat-completions client used by the Flow lab. */
public final class LlmClient {
    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");

    public static final String DEFAULT_ENDPOINT = "https://opencode.ai/inference/openai/v1/chat/completions";
    public static final String DEFAULT_MODEL = "deepseek-v4.1-flash";

    public static final String SYSTEM_PROMPT =
            "Eres la capa inteligente de un reloj Zepp OS. Recibes una transcripción de voz a texto "
            + "con la confianza de Whisper por palabra. La confianza es una señal, no una garantía. "
            + "Puede ser una pregunta, una afirmación o una acción para ejecutar EN EL RELOJ. "
            + "Corrige la transcripción con gramática y contexto, sin inventar datos. "
            + "Si la frase literal es agramatical, busca la interpretación más probable. "
            + "Si una palabra clave (número, nombre, hora, unidad o verbo de acción) tiene confianza "
            + "menor que 0.60, no la inventes: pide confirmación.\n\n"
            + "SKILLS DISPONIBLES EN EL RELOJ (usa exactamente estos ids):\n"
            + "- timer_start: args {\"seconds\": entero 1..86400}; inicia temporizador.\n"
            + "- timer_cancel: args {}; cancela temporizador.\n"
            + "- stopwatch_open, stopwatch_start: args {}; abre/inicia cronómetro.\n"
            + "- stopwatch_pause, stopwatch_resume, stopwatch_stop, stopwatch_reset: args {}.\n"
            + "- find_phone: args {}; hace sonar el teléfono.\n"
            + "- dnd_on, dnd_off: args {}; activa/desactiva No molestar.\n"
            + "- flashlight_on, flashlight_off: args {}; linterna del reloj.\n"
            + "- music_play, music_pause, music_next, music_previous: args {}; música local.\n"
            + "- alarm_set: args {\"time\":\"HH:MM\"}; crea una alarma.\n"
            + "- calendar_open: args {}; abre calendario.\n"
            + "- activity_open: args {}; abre actividad.\n"
            + "- hr_open: args {}; abre frecuencia cardíaca.\n\n"
            + "REGLAS:\n"
            + "1. Si es una pregunta, responde breve y directamente; skill=null.\n"
            + "2. Si es una acción que coincide con una skill, rellena skill y args. "
            + "No escribas URIs flex://; el teléfono las construye.\n"
            + "3. Si no hay skill adecuada, no inventes una: responde que no está disponible.\n"
            + "4. Para acciones sensibles o irreversibles (SMS, llamadas, pagos, apagar, borrar) "
            + "no hay skill; pide confirmación y no ejecutes nada.\n"
            + "5. Si falta un número, hora o nombre, o hay ambigüedad, requiere_confirmacion=true "
            + "y no elijas un skill definitivo. EXCEPCIÓN: timer_start, timer_cancel, "
            + "stopwatch_*, find_phone, dnd_*, flashlight_* y music_* son acciones reversibles: "
            + "si la intención es clara, ejecuta sin pedir confirmación aunque alguna palabra tenga "
            + "confianza baja. Para timer_start usa el número más probable; solo pide el dato si no "
            + "hay ningún número.\n"
            + "6. Responde en español y en texto apto para la pantalla pequeña del reloj.\n"
            + "7. Devuelve SOLO un objeto JSON válido, sin markdown, con este esquema:\n"
            + "{\"tipo\":\"pregunta|accion|afirmacion|dudosa\","
            + "\"texto_corregido\":\"...\","
            + "\"respuesta\":\"...\","
            + "\"skill\":\"timer_start|...|null\","
            + "\"args\":{},"
            + "\"requiere_confirmacion\":false,"
            + "\"motivo\":\"...\"}\n"
            + "Ejemplo: transcripción \"panto es la capital de Francia\"; "
            + "respuesta \"La capital de Francia es París.\"; skill null.\n"
            + "Ejemplo: \"pon un temporizador de dos minutos\"; skill \"timer_start\"; "
            + "args {\"seconds\":120}; respuesta \"Poniendo temporizador de 2 minutos.\".";

    private LlmClient() {
    }

    public static JSONObject ask(final String endpoint, final String apiKey, final String model,
                                 final int maxTokens, final String plainText,
                                 final String annotatedText, final String systemPrompt) throws Exception {
        if (endpoint == null || endpoint.trim().isEmpty()
                || apiKey == null || apiKey.trim().isEmpty()) {
            return null;
        }

        final String effectiveSystem = systemPrompt == null || systemPrompt.trim().isEmpty()
                ? SYSTEM_PROMPT : systemPrompt;
        final String user = "Transcripción literal:\n" + plainText
                + "\n\nConfianza por palabra:\n" + annotatedText
                + "\n\nDevuelve únicamente el JSON.";

        final JSONObject payload = new JSONObject();
        payload.put("model", model);
        payload.put("temperature", 0.2);
        payload.put("max_tokens", maxTokens);
        // Keep the watch response fast. DeepSeek defaults to a high reasoning
        // effort, which is unnecessary for short corrections/action routing.
        payload.put("reasoning_effort", "low");
        payload.put("response_format", new JSONObject().put("type", "json_object"));
        final JSONArray messages = new JSONArray();
        messages.put(new JSONObject().put("role", "system").put("content", effectiveSystem));
        messages.put(new JSONObject().put("role", "user").put("content", user));
        payload.put("messages", messages);

        final OkHttpClient client = new OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .writeTimeout(20, TimeUnit.SECONDS)
                .build();
        final Request request = new Request.Builder()
                .url(endpoint)
                .header("Authorization", "Bearer " + apiKey.trim())
                .header("Content-Type", "application/json")
                .post(RequestBody.create(payload.toString(), JSON))
                .build();

        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) {
                throw new IllegalStateException("HTTP " + response.code());
            }
            final String body = response.body().string();
            final JSONObject root = new JSONObject(body);
            final JSONArray choices = root.optJSONArray("choices");
            if (choices == null || choices.length() == 0) {
                throw new IllegalStateException("No choices");
            }
            final String content = choices.optJSONObject(0)
                    .optJSONObject("message")
                    .optString("content", "")
                    .trim();
            if (content.isEmpty()) {
                throw new IllegalStateException("Empty LLM content");
            }
            String clean = content;
            if (clean.startsWith("```")) {
                final int firstNewline = clean.indexOf('\n');
                if (firstNewline >= 0) {
                    clean = clean.substring(firstNewline + 1);
                }
                final int fence = clean.lastIndexOf("```");
                if (fence >= 0) {
                    clean = clean.substring(0, fence);
                }
            }
            return new JSONObject(clean.trim());
        }
    }
}
