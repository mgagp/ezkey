import React from 'react';
import {Platform, Text} from 'react-native';
import renderer from 'react-test-renderer';
import {ReleaseNotesScreen} from '../app/screens/ReleaseNotes';

const originalOs = Platform.OS;

const renderText = async (os: 'android' | 'ios'): Promise<string> => {
  Object.defineProperty(Platform, 'OS', {value: os, configurable: true});
  let tree: renderer.ReactTestRenderer;

  await renderer.act(async () => {
    tree = renderer.create(<ReleaseNotesScreen />);
  });

  return tree!.root
    .findAllByType(Text)
    .map(node => node.props.children)
    .flat()
    .join(' ');
};

describe('ReleaseNotesScreen', () => {
  afterEach(() => {
    Object.defineProperty(Platform, 'OS', {value: originalOs, configurable: true});
  });

  it('renders the official Android release content', async () => {
    const textContent = await renderText('android');

    expect(textContent).toContain('Ezkey Mobile for Android');
    expect(textContent).toContain('ezkey.org');
    expect(textContent).toContain('Requirements');
    expect(textContent).toContain('Android 17');
    expect(textContent).toContain('keys used on this phone');
    expect(textContent).not.toContain('iPhone');
    expect(textContent).not.toContain('Coming next');
    expect(textContent).not.toContain('Certificate pinning');
    expect(textContent).not.toContain('analytics');
    expect(textContent).not.toContain('experimental');
    expect(textContent).not.toContain('info@ezkey.org');
    expect(textContent).not.toContain('activation code');
  });

  it('renders the iPhone wording on iOS and never mentions Android', async () => {
    const textContent = await renderText('ios');

    expect(textContent).toContain('Ezkey Mobile for iPhone');
    expect(textContent).toContain('trusted iPhone');
    expect(textContent).toContain('iOS 15.5 or later');
    expect(textContent).toContain('Face ID or passcode');
    expect(textContent).toContain('keys used on this phone');
    expect(textContent).not.toContain('Android');
    expect(textContent).not.toContain('screen lock');
  });
});
