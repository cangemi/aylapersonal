ALTER TABLE voice_settings ALTER COLUMN voice SET DEFAULT 'pt-BR-FranciscaNeural';

UPDATE voice_settings
SET voice = 'pt-BR-FranciscaNeural'
WHERE voice NOT IN ('pt-BR-FranciscaNeural', 'pt-BR-ThalitaMultilingualNeural', 'pt-BR-AntonioNeural');

UPDATE user_agent_settings
SET voice = 'pt-BR-FranciscaNeural'
WHERE voice NOT IN ('pt-BR-FranciscaNeural', 'pt-BR-ThalitaMultilingualNeural', 'pt-BR-AntonioNeural');
