package app.weightbridge.core

import java.io.IOException

/** Palvelu hylkäsi tunnukset: käyttäjän pitää kirjautua uudelleen. */
class AuthException(message: String) : IOException(message)

/** Muu palvelinpään virhe. */
class ApiException(message: String) : IOException(message)
