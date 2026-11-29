package com.otrong.carcontrol.phone;

final class MiHomeVoice implements VoiceAdapter {
    static final String PACKAGE = "com.xiaomi.smarthome";
    private static final String[] FIELDS = {"正文", "展开正文", "标题"};

    enum Command {
        TEST(null, "测试", null),
        LOCK_TOGGLE(CarAction.LYNK_UNLOCK, "切换车锁", null),
        WINDOW_TOGGLE(CarAction.LYNK_WINDOW, "切换车窗", null),
        TRUNK_TOGGLE(CarAction.TRUNK, "切换后备箱", null),
        LOCK(CarAction.LOCK, "上锁", ControlDirection.LOCK),
        UNLOCK(CarAction.LOCK, "解锁", ControlDirection.UNLOCK),
        CLIMATE(CarAction.CLIMATE),
        WINDOW_VENT(CarAction.WINDOW_VENT, CarAction.WINDOW_VENT.label, ControlDirection.OPEN),
        TRUNK(CarAction.TRUNK),
        FIND(CarAction.FIND),
        WINDOW_OPEN(CarAction.WINDOW_OPEN, CarAction.WINDOW_OPEN.label, ControlDirection.OPEN),
        HEAT(CarAction.HEAT),
        COOL(CarAction.COOL),
        PURIFY(CarAction.PURIFY),
        DEFROST(CarAction.DEFROST),
        SENTRY(CarAction.SENTRY),
        WINDOW_CLOSE(CarAction.WINDOW_OPEN, "关窗", ControlDirection.CLOSE),
        ENGINE(null, "发动机（待验证）", null),
        SUNROOF(null, "天窗（待验证）", null);

        final String code;
        final CarAction action;
        final String label;
        private final ControlDirection requiredDirection;

        Command(CarAction action) {
            this(action, action.label, null);
        }

        Command(CarAction action, String label, ControlDirection requiredDirection) {
            this.code = "GARAGE_V1:" + name();
            this.action = action;
            this.label = label;
            this.requiredDirection = requiredDirection;
        }

        String directionBlock(ControlDirection direction) {
            return requiredDirection == null || requiredDirection == direction
                    ? "" : "当前卡片没有「" + label + "」方向的按钮";
        }

        static Command fromText(CharSequence text) {
            for (Command command : values()) {
                if (text != null && command.code.contentEquals(text)) return command;
            }
            return null;
        }
    }

    static boolean enabled(String namespace, Command command) {
        if ("ZEEKR_V1".equals(namespace)) return command == Command.TEST;
        if ("GEELY_V1".equals(namespace)) return switch (command) {
            case TEST, LOCK, UNLOCK, CLIMATE, FIND -> true;
            default -> false;
        };
        if ("LYNKCO_V1".equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, WINDOW_TOGGLE, TRUNK_TOGGLE -> true;
            default -> false;
        };
        return "GARAGE_V1".equals(namespace) && command != Command.WINDOW_CLOSE
                && command != Command.WINDOW_TOGGLE && command != Command.LOCK_TOGGLE && command != Command.TRUNK_TOGGLE
                && command != Command.ENGINE && command != Command.SUNROOF;
    }

    static Command[] commands(String namespace) {
        return java.util.Arrays.stream(Command.values()).filter(command -> enabled(namespace, command)).toArray(Command[]::new);
    }

    static CarAction action(String namespace, Command command) {
        if (!enabled(namespace, command) || "LYNKCO_V1".equals(namespace)) return null; // Resolve Lynk slots on the live card.
        return command.action;
    }

    record Match(Command command, String field) {}

    static boolean isSource(String packageName) { return PACKAGE.equals(packageName); }

    static Match match(CharSequence text, CharSequence bigText, CharSequence title) {
        return match("GARAGE_V1", text, bigText, title);
    }

    static Match match(String namespace, CharSequence text, CharSequence bigText, CharSequence title) {
        CharSequence[] values = {text, bigText, title};
        Match match = null;
        for (int index = 0; index < values.length; index++) {
            CharSequence value = values[index];
            if (value == null) continue;
            String textField = value.toString();
            int separator = textField.indexOf(':');
            if (separator < 0) continue;
            String fieldNamespace = textField.substring(0, separator);
            String action = textField.substring(separator + 1);
            Command command = null;
            for (Command candidate : Command.values()) {
                if (candidate.name().equals(action)) {
                    command = candidate;
                    break;
                }
            }
            if (command == null) continue;
            if (!namespace.equals(fieldNamespace)) {
                if (BrandConfig.options().stream().anyMatch(brand -> brand.namespace.equals(fieldNamespace))) return null;
                continue;
            }
            if (!enabled(namespace, command)) return null;
            if (match == null) match = new Match(command, FIELDS[index]);
            else if (match.command() != command) return null;
        }
        return match;
    }

    static LynkConfirmation toggle(Command command) {
        return switch (command) {
            case WINDOW_TOGGLE -> LynkConfirmation.WINDOW_TOGGLE;
            case LOCK_TOGGLE -> LynkConfirmation.LOCK_TOGGLE;
            case TRUNK_TOGGLE -> LynkConfirmation.TRUNK_TOGGLE;
            default -> null;
        };
    }

    @Override public Proposal parse(BrandConfig brand, Notice notice) {
        if (!isSource(notice.sourcePackage())) return null;
        Match match = match(brand.namespace, notice.text(), notice.bigText(), notice.title());
        if (match == null) return null;
        Command command = match.command();
        return new Proposal(ModuleRegistry.Voice.MI_HOME, brand.namespace, command == Command.TEST ? Kind.TEST : Kind.CONTROL,
                action(brand.namespace, command), command.requiredDirection, toggle(command), command.label, match.field(),
                notice.postedAt());
    }
}
