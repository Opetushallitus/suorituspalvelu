import { describe, expect, it } from 'vitest';
import { queryOptionsGetOppilaitosVuosiOptions } from './suorituspalvelu-queries';

describe('oppilaitoksen valmistumisvuosivaihtoehdot', () => {
  const { select } = queryOptionsGetOppilaitosVuosiOptions({
    oppilaitosOid: '1.2.246.562.10.12345678901',
  });

  it('sisältää backendin palauttaman oletusvuoden myös ilman sen oppilaita', () => {
    const vuodet = ['2026'];

    expect(select?.({ vuodet, oletusVuosi: '2027' })).toEqual({
      oletusVuosi: '2027',
      options: [
        { label: '2027', value: '2027' },
        { label: '2026', value: '2026' },
      ],
    });
    expect(vuodet).toEqual(['2026']);
    expect(select?.({ vuodet: [], oletusVuosi: '2027' })).toEqual({
      oletusVuosi: '2027',
      options: [{ label: '2027', value: '2027' }],
    });
  });

  it('ei toista oletusvuotta ja järjestää vuodet laskevaan järjestykseen', () => {
    expect(
      select?.({ vuodet: ['2025', '2027', '2026'], oletusVuosi: '2026' }),
    ).toEqual({
      oletusVuosi: '2026',
      options: [
        { label: '2027', value: '2027' },
        { label: '2026', value: '2026' },
        { label: '2025', value: '2025' },
      ],
    });
  });
});
