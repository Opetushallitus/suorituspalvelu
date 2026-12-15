-- Poistetaan käsin syötettyjen suoritusten poistoista jääneet lähtökoulut. Ennen kuin suorituksen poisto alkoi poistaa
-- myös version lähtökoulut, rivit jäivät kantaan vaikka versio päätettiin. Koska lähtökoulun näkyvyys päättyy nyt
-- seuraavan lähtökoulun alkaessa, tällainen rivi voisi katkaista henkilön näkyvyyden hänen todellisessa koulussaan.
--
-- Poistetaan vain rivit joiden lähteellä (henkilö, lähdejärjestelmä, lähdetunniste) ei ole voimassa olevaa versiota, jotta
-- kesken oleva tallennus (uusi versio tallennettu, lähtökoulut vielä päivittämättä) ei osu poistoon. Rajaus käsin
-- syötettyihin lähteisiin, koska vain niiden suorituksia voi poistaa. Rajaus pitää myös kyselyn nopeana: versiot-taulua
-- ei käydä kokonaan läpi vaan sitä haetaan indeksin kautta.
SET LOCAL lock_timeout = '5s';

DELETE FROM lahtokoulut l
WHERE l.lahdejarjestelma IN ('SYOTETTY_PERUSOPETUS', 'SYOTETYT_OPPIAINEET')
  AND NOT EXISTS (
    SELECT 1 FROM versiot v
    WHERE v.henkilo_oid = l.henkilo_oid
      AND v.lahdejarjestelma = l.lahdejarjestelma
      AND v.lahdetunniste = l.lahdetunniste
      AND upper(v.voimassaolo) = 'infinity'::timestamptz
  );
