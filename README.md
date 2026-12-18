# Zoya Personal AI

Zoya is a mobile-first personal AI PWA with contacts, routines, security tools, voice interaction, and server-managed AI providers.

## API Manager setup

Set either provider key in Vercel Project Settings:

- `ZOYA_GEMINI_API_KEY` for Google Gemini
- `ZOYA_OPENAI_API_KEY` for OpenAI

The generic names `GEMINI_API_KEY` and `OPENAI_API_KEY` are also supported as fallbacks.

After deployment, Zoya calls `/api/providers` to detect configured providers and `/api/chat` to send chat requests through the server. Browser API keys remain supported for local/static deployments, but server-side keys are recommended.
