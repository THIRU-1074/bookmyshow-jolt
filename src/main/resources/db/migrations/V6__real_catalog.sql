-- Replaces the fictional demo catalog of V2 with Indian films released in October and November
-- 2026 and real cinema brands, keeping ids, screens and show times so nothing else changes.
-- Titles, dates, languages, directors and cast follow the Wikipedia lists of Indian films of 2026.
-- Certificates, runtimes and genres are approximations (runtimes stay at or under 150 minutes so a
-- film plus the 15 minute buffer fits the shortest gap between slots). The poster paths follow the V2 convention; the
-- web UI draws the artwork from the title, so no image files are needed. Show formats (2D, 3D,
-- IMAX) and prices are unchanged, because the real formats are not known.
-- Movies are numbered in release-date order, so the newest release has the highest id.

UPDATE cinema SET name = 'PVR Forum Mall', address = 'Hosur Road, Koramangala, Bengaluru' WHERE id = 1;
UPDATE cinema SET name = 'PVR Phoenix Marketcity', address = 'Whitefield Main Road, Mahadevapura, Bengaluru' WHERE id = 2;
UPDATE cinema SET name = 'Sathyam Cinemas', address = 'Royapettah, Chennai' WHERE id = 3;
UPDATE cinema SET name = 'AGS Cinemas', address = 'T Nagar, Chennai' WHERE id = 4;
UPDATE cinema SET name = 'Gaiety Galaxy', address = 'Hill Road, Bandra West, Mumbai' WHERE id = 5;
UPDATE cinema SET name = 'Cinepolis Fun Republic', address = 'Link Road, Andheri West, Mumbai' WHERE id = 6;

CREATE TEMP TABLE real_movie (id INTEGER PRIMARY KEY, title TEXT, certificate TEXT, duration_minutes INTEGER,
  release_date TEXT, poster_url TEXT, description TEXT);
INSERT INTO real_movie VALUES
  (1, 'Drishyam: The Conclusion', 'UA', 140, '2026-10-02', '/img/posters/drishyam-the-conclusion.jpg', 'Directed by Abhishek Pathak. Starring Ajay Devgn, Tabu and Shriya Saran.'),
  (2, 'Bail', 'UA', 128, '2026-10-02', '/img/posters/bail.jpg', 'Directed by Pavan Wadeyar. Starring Shiva Rajkumar, Jayaram and P. Sai Kumar.'),
  (3, 'Jailer 2', 'UA', 148, '2026-10-15', '/img/posters/jailer-2.jpg', 'Directed by Nelson Dilipkumar. Starring Rajinikanth, S. J. Suryah and Suraj Venjaramoodu.'),
  (4, 'Ranabaali', 'UA', 142, '2026-10-16', '/img/posters/ranabaali.jpg', 'Directed by Rahul Sankrityan. Starring Vijay Deverakonda, Rashmika Mandanna and Arnold Vosloo.'),
  (5, 'Ramayana: Part 1', 'UA', 150, '2026-11-05', '/img/posters/ramayana-part-1.jpg', 'Directed by Nitesh Tiwari. Starring Ranbir Kapoor, Yash and Sai Pallavi.'),
  (6, 'Scene', 'UA', 135, '2026-11-06', '/img/posters/scene.jpg', 'Directed by Jithu Madhavan. Starring Suriya, Naslen, Nazriya Nazim and Anandaraj.'),
  (7, 'Bachelor Party D''eux', 'UA', 140, '2026-11-19', '/img/posters/bachelor-party-deux.jpg', 'Directed by Amal Neerad. Starring Naslen, Kunchacko Boban, Soubin Shahir and Tovino Thomas.'),
  (8, 'O.M: Operation Mole', 'UA', 145, '2026-11-20', '/img/posters/om-operation-mole.jpg', 'Directed by Rajkumar Periasamy. Starring Dhanush, Mammootty, Sai Pallavi and Sreeleela.'),
  (9, 'Aakasamlo Oka Tara', 'U', 135, '2026-11-20', '/img/posters/aakasamlo-oka-tara.jpg', 'Directed by Pavan Sadineni. Starring Dulquer Salmaan, Satvika Veeravalli and Shruti Haasan.'),
  (10, 'Hail Mary', 'UA', 120, '2026-11-26', '/img/posters/hail-mary.jpg', 'Directed by Vishnu Revikumar. Starring Kunchacko Boban, Suraj Venjaramoodu, Anu Sithara and Jagadish.'),
  (11, 'Bhogi', 'UA', 138, '2026-11-27', '/img/posters/bhogi.jpg', 'Directed by Sampath Nandi. Starring Sharwanand, Anupama Parameswaran and Dimple Hayathi.'),
  (12, 'Yeh Prem Mol Liya', 'U', 148, '2026-11-27', '/img/posters/yeh-prem-mol-liya.jpg', 'Directed by Sooraj Barjatya. Starring Ayushmann Khurrana, Sharvari and Anupam Kher.');

UPDATE movie SET
  title = (SELECT title FROM real_movie r WHERE r.id = movie.id),
  certificate = (SELECT certificate FROM real_movie r WHERE r.id = movie.id),
  duration_minutes = (SELECT duration_minutes FROM real_movie r WHERE r.id = movie.id),
  release_date = (SELECT release_date FROM real_movie r WHERE r.id = movie.id),
  poster_url = (SELECT poster_url FROM real_movie r WHERE r.id = movie.id),
  description = (SELECT description FROM real_movie r WHERE r.id = movie.id)
WHERE id BETWEEN 1 AND 12;
DROP TABLE real_movie;

DELETE FROM movie_language WHERE movie_id BETWEEN 1 AND 12;
INSERT INTO movie_language (movie_id, language) VALUES
  (1, 'hi'), (2, 'kn'), (3, 'ta'), (4, 'te'), (5, 'hi'), (6, 'ta'),
  (7, 'ml'), (8, 'ta'), (9, 'te'), (10, 'ml'), (11, 'te'), (12, 'hi');

DELETE FROM movie_genre WHERE movie_id BETWEEN 1 AND 12;
INSERT INTO movie_genre (movie_id, genre) VALUES
  (1, 'Thriller'), (1, 'Drama'),
  (2, 'Action'),
  (3, 'Action'), (3, 'Comedy'),
  (4, 'Action'), (4, 'Drama'),
  (5, 'Drama'), (5, 'Action'),
  (6, 'Drama'),
  (7, 'Comedy'),
  (8, 'Action'), (8, 'Thriller'),
  (9, 'Drama'), (9, 'Romance'),
  (10, 'Comedy'), (10, 'Thriller'),
  (11, 'Action'), (11, 'Drama'),
  (12, 'Romance'), (12, 'Drama');

-- Shows keep their time and screen. Only shows nobody has locked or booked are touched, so a
-- booking made before this migration still shows the language, format and price it was sold at.
-- The language is now one the new film is actually released in.
UPDATE show SET language =
  (SELECT l.language FROM movie_language l WHERE l.movie_id = show.movie_id
     AND (SELECT count(*) FROM movie_language x
            WHERE x.movie_id = l.movie_id AND x.language < l.language)
         = show.id % (SELECT count(*) FROM movie_language c WHERE c.movie_id = show.movie_id))
WHERE NOT EXISTS (SELECT 1 FROM seat_lock k WHERE k.show_id = show.id);

-- ends_at is the start plus the runtime plus the 15 minute cleaning buffer, so it follows the film.
UPDATE show SET ends_at = starts_at
  + ((SELECT duration_minutes FROM movie m WHERE m.id = show.movie_id) + 15) * 60000;
