package app.clavier;

/** Un moteur de dictée du clavier : du son entre, du texte sort. */
interface Moteur extends AutoCloseable {
    /** Oublie tout : nouvelle phrase. */
    void recommencer() throws Exception;
    /** Ajoute du son (16 kHz, entre -1 et 1). Vrai si le texte a changé. */
    boolean ecouter(float[] son, int n) throws Exception;
    /** Personne ne parle encore : le son d'avant peut être oublié. */
    default void silence() { }
    /** Fin de la phrase, après tant de secondes de silence : texte() est complet ensuite. */
    void finir(float calme) throws Exception;
    String texte();
    /** Le texte n'arrive-t-il qu'à la fin ? */
    default boolean differe() { return false; }
    @Override void close();
}
