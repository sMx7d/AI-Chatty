package com.itemsage;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;

/** Every failure in the mod becomes one of these, so the player always gets a clear reason. */
public final class ItemSageException extends Exception {

    public enum Kind {
        OLLAMA_DOWN("Can't reach Ollama",
                "Start the Ollama app (check the system tray), then try again."),
        OLLAMA_MODEL_MISSING("The embedding model is not installed in Ollama",
                "Run the command shown above in a terminal, wait for it to finish, then /aichatty index."),
        OLLAMA_ERROR("Ollama returned an error",
                "Make sure you have free VRAM and the model name in config/aichatty.properties is correct."),
        NO_INTERNET("Can't reach the AI service",
                "Check your internet connection, VPN or firewall, and llm.base_url in the config."),
        TIMEOUT("The request timed out",
                "The service was too slow. Try again, or raise llm.timeout_seconds in the config."),
        API_KEY_MISSING("No API key is set",
                "Open Mods -> AI Chatty -> Config (or config/aichatty.properties), add your API key, then /aichatty reload."),
        API_KEY_REJECTED("The API key was rejected (401)",
                "The key is wrong, expired or revoked. Create a new one and put it in the config, then /aichatty reload."),
        API_FORBIDDEN("Access denied by the API (403)",
                "Your account or region may not have access to this model. Try another llm.model."),
        API_NO_CREDIT("The API account is out of credit or over quota",
                "Add credit or raise the spending limit on your API account."),
        API_RATE_LIMIT("Rate limit reached (429)",
                "You're sending requests too fast. Wait a moment and ask again."),
        API_MODEL_NOT_FOUND("The AI model was not found (404)",
                "Check llm.model and llm.base_url in the config. The model may be retired or misspelled."),
        API_BAD_REQUEST("The API rejected the request (400)",
                "Details are in logs/aichatty.log. The model may not support a feature we asked for."),
        API_SERVER("The AI service had a server error",
                "This is on their side. Try again in a minute."),
        BAD_RESPONSE("The AI service sent an unreadable or empty answer",
                "Try again. If it keeps happening, check logs/aichatty.log."),
        INDEX_NOT_READY("The item index isn't ready yet",
                "Wait for the indexing progress message, or run /aichatty status."),
        NO_WORLD("You need to be in a world first",
                "Join a world or server, then try again."),
        INTERNAL("Unexpected internal error",
                "The full error is in logs/aichatty.log. Please send me that text.");

        public final String title;
        public final String hint;

        Kind(String title, String hint) { this.title = title; this.hint = hint; }
    }

    public final Kind kind;
    public final String detail;

    public ItemSageException(Kind kind, String detail) { this(kind, detail, null); }

    public ItemSageException(Kind kind, String detail, Throwable cause) {
        super(kind.title + (detail == null || detail.isBlank() ? "" : ": " + detail), cause);
        this.kind = kind;
        this.detail = detail == null ? "" : detail;
    }

    /** Turns a low-level network exception into a friendly error. */
    static ItemSageException fromNetwork(Throwable t, boolean ollama) {
        Throwable r = t;
        while (r.getCause() != null && r.getCause() != r) r = r.getCause();
        if (r instanceof SocketTimeoutException) return new ItemSageException(Kind.TIMEOUT, "", t);
        if (r instanceof ConnectException || r instanceof UnknownHostException) {
            return new ItemSageException(ollama ? Kind.OLLAMA_DOWN : Kind.NO_INTERNET, String.valueOf(r.getMessage()), t);
        }
        if (r instanceof javax.net.ssl.SSLException) {
            return new ItemSageException(Kind.NO_INTERNET, "TLS/SSL problem: " + r.getMessage(), t);
        }
        if (r instanceof java.io.IOException) {
            return new ItemSageException(ollama ? Kind.OLLAMA_ERROR : Kind.NO_INTERNET, String.valueOf(r.getMessage()), t);
        }
        return new ItemSageException(Kind.INTERNAL, r.toString(), t);
    }
}
