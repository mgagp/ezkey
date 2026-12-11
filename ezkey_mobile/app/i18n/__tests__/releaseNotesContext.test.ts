/**
 * The release notes screen asks i18next for `title`, `intro` and `requirementsBody` with
 * `{context: 'ios'}` on iPhone. Jest replaces react-i18next with a light mock, so this test runs the
 * real i18next library on the real resources to pin what the app does at runtime.
 */
import i18next from 'i18next';
import {resources} from '../resources';

const keys = ['title', 'intro', 'requirementsBody'] as const;

const create = async (lng: 'en' | 'fr') => {
  const instance = i18next.createInstance();
  await instance.init({lng, fallbackLng: 'en', resources, interpolation: {escapeValue: false}});
  return instance;
};

describe('release notes iPhone wording (i18next context)', () => {
  it.each(['en', 'fr'] as const)('%s: the ios context resolves the iPhone wording', async lng => {
    const t = (await create(lng)).t;

    for (const key of keys) {
      const ios = t(`releaseNotes.${key}`, {context: 'ios'});
      expect(ios).toBe(resources[lng].translation.releaseNotes[`${key}_ios` as const]);
      expect(ios).not.toMatch(/Android/);
    }
  });

  it.each(['en', 'fr'] as const)('%s: no context keeps the Android wording', async lng => {
    const t = (await create(lng)).t;

    for (const key of keys) {
      expect(t(`releaseNotes.${key}`, {context: undefined})).toBe(
        resources[lng].translation.releaseNotes[key],
      );
    }
  });

  it('every iPhone key exists in both languages', () => {
    for (const lng of ['en', 'fr'] as const) {
      for (const key of keys) {
        expect(resources[lng].translation.releaseNotes).toHaveProperty(`${key}_ios`);
      }
    }
  });
});
