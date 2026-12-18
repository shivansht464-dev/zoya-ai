export default function handler(req, res) {
  if (req.method !== 'GET') {
    res.setHeader('Allow', 'GET');
    return res.status(405).json({ error: 'Method not allowed' });
  }

  const providers = {
    GEMINI: Boolean(process.env.ZOYA_GEMINI_API_KEY || process.env.GEMINI_API_KEY),
    OPENAI: Boolean(process.env.ZOYA_OPENAI_API_KEY || process.env.OPENAI_API_KEY)
  };

  return res.status(200).json({
    providers,
    defaultProvider: providers.GEMINI ? 'GEMINI' : providers.OPENAI ? 'OPENAI' : null
  });
}
