const MAX_HISTORY = 8;

function json(res, status, body) {
  res.setHeader('Content-Type', 'application/json');
  return res.status(status).json(body);
}

async function callGemini(apiKey, systemPrompt, history) {
  const contents = history.map((item) => ({
    role: item.isUser ? 'user' : 'model',
    parts: [{ text: String(item.text || '') }]
  }));

  const url = `https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=${encodeURIComponent(apiKey)}`;
  const response = await fetch(url, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      systemInstruction: { parts: [{ text: systemPrompt }] },
      contents
    })
  });

  if (!response.ok) {
    throw new Error(`Gemini API ${response.status}`);
  }
  const data = await response.json();
  return data.candidates?.[0]?.content?.parts?.[0]?.text?.trim() || 'No response.';
}

async function callOpenAI(apiKey, systemPrompt, history) {
  const messages = [{ role: 'system', content: systemPrompt }].concat(
    history.map((item) => ({
      role: item.isUser ? 'user' : 'assistant',
      content: String(item.text || '')
    }))
  );

  const response = await fetch('https://api.openai.com/v1/chat/completions', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Authorization: `Bearer ${apiKey}`
    },
    body: JSON.stringify({
      model: 'gpt-4o-mini',
      messages,
      temperature: 0.7
    })
  });

  if (!response.ok) {
    throw new Error(`OpenAI API ${response.status}`);
  }
  const data = await response.json();
  return data.choices?.[0]?.message?.content?.trim() || 'No response.';
}

export default async function handler(req, res) {
  if (req.method !== 'POST') {
    res.setHeader('Allow', 'POST');
    return json(res, 405, { error: 'Method not allowed' });
  }

  const body = req.body || {};
  const provider = String(body.provider || 'GEMINI').toUpperCase();
  const systemPrompt = String(body.systemPrompt || '').slice(0, 12000);
  const history = Array.isArray(body.history) ? body.history.slice(-MAX_HISTORY) : [];

  if (!systemPrompt) {
    return json(res, 400, { error: 'systemPrompt is required' });
  }

  const envKey = provider === 'OPENAI'
    ? process.env.ZOYA_OPENAI_API_KEY || process.env.OPENAI_API_KEY
    : process.env.ZOYA_GEMINI_API_KEY || process.env.GEMINI_API_KEY;
  const apiKey = envKey || String(body.apiKey || '').trim();

  if (!apiKey) {
    return json(res, 503, { error: 'No server API key configured', provider });
  }

  try {
    const reply = provider === 'OPENAI'
      ? await callOpenAI(apiKey, systemPrompt, history)
      : await callGemini(apiKey, systemPrompt, history);
    return json(res, 200, { reply, provider });
  } catch (error) {
    return json(res, 502, { error: error.message });
  }
}
