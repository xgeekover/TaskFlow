import { ActionIcon, Menu, type MantineColorScheme, useMantineColorScheme } from '@mantine/core';
import { type ComponentType, useState } from 'react';
import { useTranslation } from 'react-i18next';

import { COLOR_SCHEME_CHOICES, type ColorSchemeChoice } from '@/app/providers/color-scheme-config';

import { MonitorIcon, MoonIcon, SunIcon } from './icons';

/** Each choice's label key (common namespace) and the icon the trigger shows while it is the setting. */
const CHOICES: Record<ColorSchemeChoice, { label: 'dark' | 'light' | 'system'; Icon: ComponentType }> = {
  dark: { label: 'dark', Icon: MoonIcon },
  light: { label: 'light', Icon: SunIcon },
  auto: { label: 'system', Icon: MonitorIcon },
};

function isChoice(value: string): value is ColorSchemeChoice {
  return (COLOR_SCHEME_CHOICES as readonly string[]).includes(value);
}

/**
 * The colour-scheme menu (D-121) — in the auth screens' header and the signed-in header: 다크 / 라이트 / 시스템
 * (Dark / Light / System, `auto` = the OS `prefers-color-scheme`, followed live). The choice applies at once and is
 * remembered in this browser only (`colorSchemeManager`, providers/color-scheme.ts), never on the account.
 *
 * The trigger's name stays "테마" / "Theme" whatever the setting (its icon shows the setting and is hidden from
 * assistive technology); the radio items' `aria-checked` tells the setting. Like the board card's status menu, the
 * menu opens on the checked item instead of Mantine's hidden focus placeholder (axe aria-required-children), and the
 * focus mark follows the focus so Mantine's second autofocus timer does not undo a fast arrow key (DEF-20261114-01).
 * Enter and Space open it like any button; ArrowDown on the button opens it too (the WAI-ARIA menu button pattern —
 * Mantine 9.7.3's Menu.Target handles only the click), so the menu is controlled here.
 */
export function ColorSchemeMenu() {
  const { t } = useTranslation();
  const { colorScheme, setColorScheme } = useMantineColorScheme();
  const current: ColorSchemeChoice = colorScheme;
  const [opened, setOpened] = useState(false);
  const [focused, setFocused] = useState<ColorSchemeChoice | null>(null);
  const autofocus = focused ?? current;
  const { Icon } = CHOICES[current];

  return (
    <Menu
      opened={opened}
      onChange={(next) => {
        setOpened(next);
        setFocused(null);
      }}
      position="bottom-end"
      withinPortal
      withInitialFocusPlaceholder={false}
    >
      <Menu.Target>
        <ActionIcon
          variant="subtle"
          color="gray"
          size="lg"
          aria-label={t('colorScheme.label')}
          onKeyDown={(event) => {
            if (event.key === 'ArrowDown' && !opened) {
              event.preventDefault();
              setOpened(true);
            }
          }}
        >
          <Icon />
        </ActionIcon>
      </Menu.Target>
      <Menu.Dropdown>
        <Menu.RadioGroup
          value={current}
          onChange={(value) => {
            if (isChoice(value)) {
              setColorScheme(value satisfies MantineColorScheme);
            }
          }}
        >
          {COLOR_SCHEME_CHOICES.map((choice) => (
            <Menu.RadioItem
              key={choice}
              value={choice}
              closeMenuOnClick
              data-autofocus={choice === autofocus || undefined}
              onFocus={() => setFocused(choice)}
            >
              {t(`colorScheme.${CHOICES[choice].label}`)}
            </Menu.RadioItem>
          ))}
        </Menu.RadioGroup>
      </Menu.Dropdown>
    </Menu>
  );
}
