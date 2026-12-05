package ru.denchik.brain;

/** Переводит события в короткие фразы по-русски: из них нейросеть узнаёт, что только что произошло. */
public final class Narrator {
    private Narrator() {
    }

    /** null, если о событии рассказывать не нужно. */
    public static String describe(Event event) {
        String who = event.name() == null || event.name().isEmpty() ? "игрок" : event.name();
        String detail = event.detail() == null ? "" : event.detail();
        String note = detail.isEmpty() || detail.length() > 30 ? "" : " (" + detail + ")";
        return switch (event.type()) {
            case JOIN -> who + " зашёл в мир";
            case PET -> who + " погладил тебя";
            case GIFT, GIFT_FOOD, GIFT_WEAPON -> who + " отдал тебе предмет" + note;
            case HIT_ME -> who + " ударил тебя";
            case KNOCKED_OUT -> "тебя вырубили, ты лежишь без сознания";
            case WOKEN -> "ты очнулся";
            case PLAYER_DIED -> who + " погиб" + note;
            case PLAYER_HURT -> who + " получил урон" + note;
            case PLAYER_ATTACKED -> "на " + who + " напал моб" + note;
            case PLAYER_KILLED_MOB -> who + " убил моба" + note;
            case I_KILLED_MOB -> "ты убил моба" + note;
            case DEFENDED_ME -> who + " защитил тебя" + note;
            case PLAYER_MINED_ORE -> who + " добыл руду" + note;
            case PICKED_ITEM -> "ты подобрал предмет" + note;
            case PICKED_FLOWER -> "ты сорвал цветок";
            case ATE -> "ты поел";
            case NIGHTFALL -> "наступила ночь";
            case SUNRISE -> "наступил рассвет";
            case RAIN_START -> "начался дождь";
            case RAIN_STOP -> "дождь закончился";
            case THUNDER -> "началась гроза";
            case NEW_DIMENSION -> "вы попали в другое измерение";
            case CREEPER_NEAR -> "рядом крипер";
            case WARNED -> "ты предупредил игрока об опасности";
            case HELPED_FOOD -> "ты поделился едой";
            case HELPED_TORCH -> "ты поставил факел";
            case HELPED_DEFEND -> "ты защитил игрока";
            case ME_HURT -> "тебе нанесли урон" + note;
            case THREAT_SPOTTED -> "ты заметил опасность" + note;
            case ALL_CLEAR -> "опасность миновала";
            case PLAYER_SLEEP -> who + " лёг спать";
            case PLAYER_OPENED_CHEST -> who + " открыл сундук";
            case PLAYER_HIT_ANIMAL -> who + " ударил животное";
            case FOUND_TREASURE -> "ты заметил ценный предмет" + note;
            case BACKPACK_FULL -> "твой рюкзак полон";
            case PLAYER_CHOPPED -> who + " рубит дерево";
            case PLAYER_DUG -> who + " копает";
            case PLAYER_PLACED -> who + " ставит блоки";
            case LEVEL_UP -> "ты стал сильнее: новый уровень развития";
            case MINED -> "ты закончил добычу по просьбе";
            case PRANKED -> "ты пошутил над игроком";
            case CRAFTED -> "ты смастерил инструменты";
            case ARMORED -> "ты надел броню";
            case STARED -> who + " уже давно пристально на тебя смотрит";
            case LOITER -> who + " долго просто стоит на месте и ничего не делает";
            case CLOSE -> who + " подошёл к тебе вплотную и стоит рядом";
            case BED_BROKEN -> who + " сломал твою кровать";
            case NOTE -> who + " попросил запомнить: " + detail;
            default -> null;
        };
    }
}
